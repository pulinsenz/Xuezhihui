"""
任务存储：长任务消息队列（Redis List）+ 任务状态（Redis Hash）。
Java 提交任务（LPUSH 消息 + 写 Hash 状态），本服务 worker 消费（BRPOP）执行并更新状态，
前端通过 Java /task/{id} 轮询状态。队列与状态共用 Redis，与 Java 端 key 约定一致。
"""
import json
import os

from typing import Optional

import redis

from utils.logger_util import get_logger

PREFIX_TASK = "xzh:task:"
logger = get_logger("task_store")


class TaskStore:
    """基于 Redis 的长任务队列与状态存取（独立连接，BRPOP 阻塞不占用会话连接）"""

    def __init__(self, host: str = None, port: int = None):
        self.client = redis.Redis(
            host=host or os.getenv("REDIS_HOST", "localhost"),
            port=port or int(os.getenv("REDIS_PORT", "6379")),
            password=os.getenv("REDIS_PASSWORD", "") or None,
            db=0,
            decode_responses=True,
            protocol=2,  # 兼容旧版 Redis（RESP2）
            # 必须 > brpop 的 timeout(5)：redis-py 8.x 默认 socket_timeout=5，
            # 恰好等于 BRPOP 服务端超时，空轮询会卡 ~60s 再抛
            # "Timeout reading from socket"（踩坑见 改错.md 长任务消息队列）
            socket_timeout=10,
        )

    def brpop(self, queue: str, timeout: int = 5) -> Optional[dict]:
        """阻塞取任务，超时返回 None"""
        item = self.client.brpop(queue, timeout=timeout)
        if not item:
            return None
        _, raw = item
        return json.loads(raw)

    def update_status(self, task_id: str, status: str, message: str = None, **extra) -> None:
        """更新任务状态（Redis Hash），message 截断防撑爆。
        注意：本机 Redis 为 3.2（老 Windows 版），HSET 只支持单字段
        （多字段 HSET 是 Redis 4.0+ 才支持，会报 wrong number of arguments），
        因此在事务里逐字段写，确保轮询读不到更新一半的状态。
        """
        mapping = {"status": status}
        if message is not None:
            mapping["message"] = str(message)[:500]
        if extra:
            mapping.update(extra)
        key = PREFIX_TASK + task_id
        with self.client.pipeline() as pipe:
            for field, value in mapping.items():
                pipe.hset(key, field, value)
            # 终态也保留可查（前端轮询），24h 后自动清理。
            pipe.expire(key, 3600 * 24)
            pipe.execute()

    def update_progress(self, task_id: str, stage: str, completed: int = None, total: int = None) -> None:
        key = PREFIX_TASK + task_id
        try:
            with self.client.pipeline() as pipe:
                pipe.hset(key, "stage", stage)
                if total is None:
                    pipe.hdel(key, "completed", "total")
                else:
                    pipe.hset(key, "total", total)
                    if completed is None:
                        pipe.hdel(key, "completed")
                    else:
                        pipe.hset(key, "completed", completed)
                pipe.expire(key, 3600 * 24)
                pipe.execute()
        except redis.RedisError:
            logger.warning("任务进度写入失败: task_id=%s, stage=%s", task_id, stage, exc_info=True)

    def get_task(self, task_id: str) -> Optional[dict]:
        return self.client.hgetall(PREFIX_TASK + task_id) or None
