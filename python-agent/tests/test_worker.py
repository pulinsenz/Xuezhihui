"""长任务 worker 测试：消费队列执行向量化、状态流转、回调 Java 回写"""
from config import settings

from storage.task_store import TaskStore
from worker.vectorize_worker import VectorizeWorker


def test_task_store_socket_timeout_greater_than_brpop():
    """回归：redis-py 8.x 默认 socket_timeout=5 恰好等于 BRPOP timeout=5，
    空轮询会卡 ~60s 抛 'Timeout reading from socket'（本机旧版 Redis 实测复现）。
    socket_timeout 必须大于 brpop timeout，否则队列空时 worker 每轮阻塞近一分钟。"""
    ts = TaskStore()
    kwargs = ts.client.connection_pool.connection_kwargs
    brpop_timeout = 5  # task_store.brpop 的默认 timeout
    assert kwargs.get("socket_timeout", 0) > brpop_timeout, (
        f"socket_timeout={kwargs.get('socket_timeout')} 必须 > brpop timeout={brpop_timeout}"
    )


class FakeTaskStore:
    """记录 update_status 调用，不连真实 Redis"""

    def __init__(self):
        self.calls = []
        self.progress = []

    def update_status(self, task_id, status, message=None, **extra):
        self.calls.append({"task_id": task_id, "status": status, "message": message, "extra": extra})

    def update_progress(self, task_id, stage, completed=None, total=None):
        self.progress.append((task_id, stage, completed, total))

    def brpop(self, queue, timeout=5):
        return None


def _task(**overrides):
    base = {"task_id": "t1", "knowledge_id": "k1", "doc_id": "d1",
            "file_url": "/data/files/course.txt", "name": "course.txt"}
    base.update(overrides)
    return base


def test_handle_success_updatesStatusAndCallbacks(monkeypatch):
    store = FakeTaskStore()
    worker = VectorizeWorker(store)
    def vectorize(*args, report_progress):
        report_progress("CHUNKING")
        report_progress("INDEXING", total=3)
        return 3

    monkeypatch.setattr("worker.vectorize_worker.process_vectorize", vectorize)
    callbacks = []

    def save(doc_id, status, err):
        assert store.calls[-1]["status"] == "PROCESSING"
        callbacks.append((doc_id, status))
        return True

    worker._callback_java = save

    worker._handle(_task())

    statuses = [c["status"] for c in store.calls]
    assert statuses == ["PROCESSING", "SUCCESS"], f"状态应 PROCESSING→SUCCESS，实际 {statuses}"
    assert store.progress == [
        ("t1", "CHUNKING", None, None), ("t1", "INDEXING", None, 3), ("t1", "SAVING", None, None),
    ]
    assert callbacks == [("d1", "SUCCESS")], "成功后应回调 Java 回写 MySQL"


def test_handle_failure_updatesFailedAndCallbacks(monkeypatch):
    store = FakeTaskStore()
    worker = VectorizeWorker(store)

    def boom(*a, **k):
        raise RuntimeError("解析失败")

    monkeypatch.setattr("worker.vectorize_worker.process_vectorize", boom)
    callbacks = []
    worker._callback_java = lambda doc_id, status, err: callbacks.append((doc_id, status, err))

    worker._handle(_task())

    statuses = [c["status"] for c in store.calls]
    assert statuses == ["PROCESSING", "FAILED"]
    assert callbacks == [("d1", "FAILED", "解析失败")]
    failed = [c for c in store.calls if c["status"] == "FAILED"][0]
    assert "解析失败" in failed["message"]


def test_worker_loop_continues_on_error(monkeypatch):
    """单次任务异常不拖垮 worker 主循环：异常被捕获，循环继续消费"""
    store = FakeTaskStore()
    worker = VectorizeWorker(store)
    monkeypatch.setattr("worker.vectorize_worker.time.sleep", lambda s: None)

    state = {"count": 0}

    def brpop(queue, timeout=5):
        if state["count"] == 0:
            state["count"] += 1
            raise RuntimeError("redis 瞬时错误")
        # 第二次：设置停止信号并返回空，让循环正常退出（验证异常后仍继续消费）
        worker._stop.set()
        return None

    store.brpop = brpop
    worker._run()  # 不应抛异常
    assert state["count"] == 1, "第一次的异常应被捕获，worker 继续消费"


# ---- 回调 Java（信任边界：Python 不直连 MySQL，回写走 internal 接口） ----

class FakeHttpClient:
    """替代共享 httpx.Client：捕获 post 参数（生产代码已复用 java_client 连接池）"""
    trust_env = False

    def __init__(self, capture):
        self._capture = capture

    def post(self, url, json=None, headers=None, timeout=None):
        self._capture.update({"url": url, "json": json, "headers": headers})
        return FakeResp()


class FakeResp:
    status_code = 200

    def json(self):
        return {"code": 0}


def test_callback_java_sends_token(monkeypatch):
    monkeypatch.setattr(settings, "java_token", "t")
    monkeypatch.setattr(settings, "java_base_url", "http://java:8123/api")
    captured = {}

    monkeypatch.setattr("worker.vectorize_worker.get_shared_client",
                        lambda: FakeHttpClient(captured))
    assert VectorizeWorker(FakeTaskStore())._callback_java("d1", "SUCCESS", None)

    assert captured["url"] == "http://java:8123/api/internal/agent/vector-callback"
    assert captured["json"] == {"doc_id": "d1", "status": "SUCCESS"}
    assert captured["headers"]["X-Agent-Token"] == "t"
    import utils.java_client as jc
    assert jc.get_shared_client().trust_env is False, "内部回调应直连，避开系统代理"


def test_callback_java_with_error_msg(monkeypatch):
    monkeypatch.setattr(settings, "java_token", "t")
    monkeypatch.setattr(settings, "java_base_url", "http://java:8123/api")
    captured = {}

    monkeypatch.setattr("worker.vectorize_worker.get_shared_client",
                        lambda: FakeHttpClient(captured))
    VectorizeWorker(FakeTaskStore())._callback_java("d1", "FAILED", "解析失败")
    assert captured["json"] == {"doc_id": "d1", "status": "FAILED", "error_msg": "解析失败"}


def test_callback_java_no_token_skipped(monkeypatch):
    monkeypatch.setattr(settings, "java_token", "")

    def _no_request():
        raise AssertionError("不应发起请求")

    monkeypatch.setattr("worker.vectorize_worker.get_shared_client", _no_request)
    VectorizeWorker(FakeTaskStore())._callback_java("d1", "SUCCESS", None)
