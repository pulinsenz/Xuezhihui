# 学智汇

面向校园与学习场景的共享知识库问答系统。上传课程资料、教务文档或学习笔记后，可以围绕指定知识库提问、查看回答引用，也可以将资料整理成带章节目录和交叉链接的 AI Wiki。

**Vue 3 · Spring Boot 3 · FastAPI · LangGraph · Milvus**

[界面演示](#界面演示) · [快速启动](#快速启动) · [系统架构](#系统架构) · [接口与开发](#接口与开发)

## 界面演示

以下截图来自本地浏览器，使用 HTTP 缓存示例知识库。截图中的引用和 Wiki 内容取自或改编自 Mozilla Contributors 的 MDN 中文文档，采用 [CC BY-SA 2.5 或更高版本](https://creativecommons.org/licenses/by-sa/2.5/)。原文见 [HTTP 缓存](https://developer.mozilla.org/zh-CN/docs/Web/HTTP/Guides/Caching)、[HTTP 条件请求](https://developer.mozilla.org/zh-CN/docs/Web/HTTP/Guides/Conditional_requests)和 [HTTP 内容协商](https://developer.mozilla.org/zh-CN/docs/Web/HTTP/Guides/Content_negotiation)。

### AI 对话

选择知识库后发起 SSE 流式问答，按引用查看原始文档切片或 Wiki 章节。历史会话支持搜索、置顶和导出，作者也可配置知识库的常用问题。

![AI 对话展示 ETag 问答与知识库引用](assets/readme/chat.png)

### AI Wiki

由知识库文档异步生成章节。左侧目录可切换知识库和章节，正文中的交叉链接可打开同库主题。作者和协作者可编辑页面或查看生成进度，生成页面也会写回向量索引，供后续问答检索。

![AI Wiki 展示 HTTP 缓存知识库的目录与章节正文](assets/readme/wiki.png)

### 知识库管理

支持批量上传文档、跟踪入库进度、管理协作者和维护常用问题。

![知识库详情展示文档列表和入库状态](assets/readme/knowledge.png)

### 公开知识库

按关键词查找其他用户共享的知识库。可以收藏常用知识库，也可以将其复制为可编辑副本。

![公开知识库展示搜索结果、收藏和复制副本的入口](assets/readme/public-knowledge.png)

### 文档切片

通过「切片查询」切换知识库和已入库文档，分页查看切片正文。作者和协作者可以在这里查看切片与入库进度。

![切片查询展示 HTTP 缓存文档的目录、切片正文和当前结果范围](assets/readme/document-chunks.png)

### 检索测试

输入查询后，查看当前问答配置下的前五条候选切片、来源、关键词与向量排名、重排得分和耗时。

![检索测试展示 HTTP 缓存查询的候选切片与排序信息](assets/readme/retrieval.png)

### 用户管理

管理员可按账号、昵称或状态筛选用户，并禁用或恢复账号。超级管理员可以将其他用户在普通用户与管理员之间切换。截图使用演示账号。

![用户管理展示示例账号的角色、状态和管理操作](assets/readme/user-management.png)

## 快速启动

本地使用 Docker Compose 运行后端和中间件，使用 Vite 启动前端。准备 Docker、Docker Compose，以及 Node.js 20.19+（20.x）或 22.12+。

### 1. 配置环境变量

在项目根目录复制模板。

```bash
cp .env.example .env
```

| 配置项 | 用途 |
| --- | --- |
| `DEEPSEEK_API_KEY` | 默认模型与管理员问答使用的密钥 |
| `USER_API_KEY`、`USER_LLM_BASE_URL`、`USER_LLM_MODEL` | 普通用户问答的密钥、OpenAI 兼容服务地址与对应模型名 |
| `AGENT_TOKEN`、`JWT_SECRET` | Java 与 Python 内部鉴权、登录签名。分别使用至少 32 字节的随机值 |
| `ADMIN_PASSWORD` | 可选，首次创建 `admin` 时使用。留空会生成随机密码并在 Java 容器日志中输出一次 |

MySQL、Redis、MinIO 和 COS 的配置说明见 [`.env.example`](.env.example)。

### 2. 启动后端

全新环境的模型缓存为空，而 Compose 默认使用离线模型加载。先联网填充共享缓存，再启动后端。

```bash
docker compose build python-agent
docker compose run --rm --no-deps -e HF_HUB_OFFLINE=0 -e TRANSFORMERS_OFFLINE=0 python-agent python -c '
from config import settings
from storage.embedding import EmbeddingModel
from transformers import AutoModelForSequenceClassification, AutoTokenizer

EmbeddingModel(settings.embedding_model)
AutoTokenizer.from_pretrained(settings.reranker_model)
AutoModelForSequenceClassification.from_pretrained(settings.reranker_model)
'
docker compose up -d --build java-backend python-agent
docker compose ps
```

已有模型缓存时，直接执行 `docker compose up -d --build java-backend python-agent`。MySQL 首次创建数据卷时会执行 [初始化 SQL](java-backend/sql/init.sql)。

### 3. 启动前端

在另一个终端运行以下命令，打开 `http://localhost:5173` 注册或登录。Vite 会把 `/api` 转发到 Java 服务。

```bash
cd frontend
npm ci
npm run dev
```

登录后，在「我的知识库」新建知识库并上传资料。看到文档入库成功后，在「AI 对话」选择该知识库提问，或从知识库详情生成 Wiki。仓库附带的 [MDN 中文 HTTP 指南采集脚本](scripts/crawl_kb_docs.py) 可用来准备示例资料，在根目录运行 `python scripts/crawl_kb_docs.py` 即可下载。

| 本地服务 | 地址 |
| --- | --- |
| Java 接口文档（Knife4j） | `http://localhost:8123/api/doc.html` |
| Java 健康检查 | `http://localhost:8123/api/actuator/health` |
| Python Agent 健康检查 | `http://localhost:8000/health` |
| MinIO 控制台 | `http://localhost:9051` |
| MySQL | `127.0.0.1:3307` |

用 `docker compose logs -f java-backend python-agent` 查看日志，或在项目根目录运行 `docker compose down` 停止服务。生产前端由 Nginx 提供 HTTPS，证书路径和端口映射见 [生产编排](docker-compose.prod.yml)，部署入口见 [`deploy.sh`](deploy.sh)。

## 系统架构

```mermaid
flowchart LR
    Web["Vue 3 前端"] <-->|"HTTP / SSE"| Java["Spring Boot<br/>鉴权、知识库、会话"]
    Java <-->|"Agent API / 内部回调"| Python["FastAPI / LangGraph<br/>问答、检索、Wiki"]
    Java --> MySQL[("MySQL")]
    Java -->|"提交异步任务"| Redis[("Redis")]
    Python -->|"消费任务、会话和缓存"| Redis
    Java -->|"保存上传文档"| Files[("共享文件卷")]
    Python -->|"读取文档"| Files
    Python --> Milvus[("Milvus")]
    Python --> LLM["DeepSeek / OpenAI 兼容模型"]
```

- **文档入库** · Java 校验并保存上传文档，通过 Redis 提交任务。Python Worker 解析、分块并写入 Milvus，再回调 Java 更新文档状态。
- **问答路由** · LangGraph 按问题分流。知识库问答走 BM25 与向量混合检索、可配置的交叉编码器重排和证据校验，证据不足时可再次检索。业务问题由工具回调 Java，通用对话可直接生成。Java 将回答通过 SSE 转发至浏览器。
- **目录与来源** · 全库概览读取有权访问的 Wiki 目录，尚未生成 Wiki 时使用原始文档目录。追问回答依据时读取该历史回答保存的引用。
- **AI Wiki** · Python Worker 从源文档规划目录、撰写 Markdown 章节并建立索引。Java 在生成成功后保存页面，供前端浏览和编辑。
- **会话与缓存** · MySQL 保存会话、消息和引用。Redis 保存 Agent 会话上下文与首问答案缓存。知识库入库、删除向量或更新 Wiki 后，相关缓存会失效。

## 接口与开发

### 主要接口

下表为 Java 对外接口。完整列表可在本地 Knife4j 查看，Python 内部路由见 [`python-agent/api/`](python-agent/api)。

| 方法与路径 | 用途 |
| --- | --- |
| `POST /api/chat/stream` | 提交对话请求并接收 SSE |
| `GET /api/chat/sessions/{sessionId}/history` | 读取历史消息与引用 |
| `PUT /api/chat/sessions/{sessionId}/pin` | 置顶或取消置顶 |
| `PUT /api/chat/sessions/{sessionId}/messages/{messageId}/feedback` | 保存或取消回答评价 |
| `POST /api/knowledge/{id}/upload` | 上传文档 |
| `GET /api/knowledge/{id}/docs?includeProgress=true` | 查询文档列表，作者和协作者可读取切片与入库进度 |
| `GET /api/knowledge/{id}/docs/{docId}/chunks` | 分页读取文档切片 |
| `POST /api/knowledge/{id}/retrieval-test` | 调试混合检索 |
| `GET / PUT /api/knowledge/{id}/questions` | 读取或由作者更新知识库常用问题 |
| `POST /api/knowledge/{id}/wiki/generate` | 提交 Wiki 生成任务 |
| `GET /api/knowledge/{id}/wiki/progress` | 作者和协作者查询最近一次 Wiki 生成进度 |
| `GET /api/task/{id}` | 查询异步任务状态 |

### 仓库导航

| 路径 | 主要内容 |
| --- | --- |
| [`frontend/`](frontend) | Vue 3、Element Plus、Pinia、Vite 和页面测试 |
| [`java-backend/`](java-backend) | Spring Boot、MyBatis-Plus、OpenFeign、鉴权和业务接口 |
| [`python-agent/`](python-agent) | FastAPI、LangGraph、检索、文档处理和 Wiki Worker |
| [`docker-compose.yml`](docker-compose.yml) | 应用服务及 MySQL、Redis、Milvus、etcd、MinIO |
| [`docker-compose.pull-mirror.yml`](docker-compose.pull-mirror.yml) | 镜像拉取加速覆盖配置 |
| [项目结构](docs/项目结构.md) | 模块划分与实现说明 |
