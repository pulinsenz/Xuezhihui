package com.agent.rag.service.impl;

import cn.hutool.core.util.IdUtil;
import cn.hutool.json.JSONUtil;
import com.agent.rag.common.ErrorCode;
import com.agent.rag.dto.req.VectorizeCallbackRequest;
import com.agent.rag.dto.resp.TaskProgressVO;
import com.agent.rag.dto.resp.TaskVO;
import com.agent.rag.entity.KnowledgeDoc;
import com.agent.rag.entity.User;
import com.agent.rag.exception.BusinessException;
import com.agent.rag.mapper.KnowledgeDocMapper;
import com.agent.rag.service.TaskService;
import com.agent.rag.storage.FileStorageService;
import com.agent.rag.util.UserContext;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.data.redis.serializer.RedisSerializer;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 长任务服务实现：Redis List 消息队列 + 任务状态 Redis Hash
 * <p>
 * 消息流：Java 提交（LPUSH）→ Python worker 消费（BRPOP）执行 → 完成后回调 Java 回写 MySQL。
 * 任务状态存 Redis Hash（key=xzh:task:{id}），前端通过 TaskController 轮询，规避 HTTP 超时。
 *
 * @author pulinsenz
 */
@Slf4j
@Service
public class TaskServiceImpl implements TaskService {

    private static final String TASK_KEY_PREFIX = "xzh:task:";
    private static final String LATEST_KEY_PREFIX = TASK_KEY_PREFIX + "latest:";
    private static final long TASK_TTL_SECONDS = 24 * 60 * 60;
    private static final List<String> PROGRESS_FIELDS = List.of("status", "stage", "completed", "total");
    // 任务和索引在入队时同时生效，避免查询到尚未提交的任务或并发提交覆盖顺序错乱。
    private static final DefaultRedisScript<Long> ENQUEUE_TASK = new DefaultRedisScript<>("""
            if ARGV[1] == 'wiki' then
                local latestId = redis.call('GET', KEYS[2])
                if latestId then
                    local status = redis.call('HGET', ARGV[7] .. latestId, 'status')
                    if status == 'PENDING' or status == 'PROCESSING' then
                        return 0
                    end
                end
            end
            redis.call('HMSET', KEYS[1], 'type', ARGV[1], 'status', 'PENDING',
                'create_time', ARGV[2], 'user_id', ARGV[3])
            redis.call('EXPIRE', KEYS[1], ARGV[4])
            redis.call('LPUSH', KEYS[3], ARGV[5])
            redis.call('SETEX', KEYS[2], ARGV[4], ARGV[6])
            return 1
            """, Long.class);

    @Resource
    private StringRedisTemplate stringRedisTemplate;

    @Resource
    private KnowledgeDocMapper knowledgeDocMapper;

    @Resource
    private FileStorageService fileStorageService;

    @Value("${app.task.queue-vectorize}")
    private String queueVectorize;

    @Value("${app.task.queue-wiki}")
    private String queueWiki;

    @Override
    public String publishVectorize(Long knowledgeId, Long docId, String fileUrl, String name) {
        String taskId = IdUtil.getSnowflakeNextIdStr();

        // 1. 任务消息（Python worker 消费）：file_url 为 COS 私有对象时带临时签名（2h），
        //    python worker 无需 COS 凭证即可拉取；本地路径原样透传（worker 直读共享卷）
        Map<String, Object> message = new HashMap<>();
        message.put("task_id", taskId);
        message.put("knowledge_id", String.valueOf(knowledgeId));
        message.put("doc_id", String.valueOf(docId));
        message.put("file_url", fileStorageService.presignedUrl(fileUrl, 7200));
        message.put("name", name);

        enqueue(taskId, "vectorize", docId, queueVectorize, message);
        log.info("向量化任务已提交: taskId={}, docId={}, queue={}", taskId, docId, queueVectorize);
        return taskId;
    }

    @Override
    public String publishWiki(Long knowledgeId, List<KnowledgeDoc> docs) {
        String taskId = IdUtil.getSnowflakeNextIdStr();

        // 1. 任务消息（Python Wiki worker 消费）：docs 为知识库全部未删除文档，
        //    file_url 为 COS 私有对象时带临时签名（2h），python worker 无需 COS 凭证即可拉取
        List<Map<String, Object>> docItems = new ArrayList<>();
        for (KnowledgeDoc doc : docs) {
            Map<String, Object> item = new HashMap<>();
            item.put("doc_id", String.valueOf(doc.getId()));
            item.put("name", doc.getName());
            item.put("file_url", fileStorageService.presignedUrl(doc.getFileUrl(), 7200));
            docItems.add(item);
        }
        Map<String, Object> message = new HashMap<>();
        message.put("task_id", taskId);
        message.put("knowledge_id", String.valueOf(knowledgeId));
        message.put("docs", docItems);

        if (!enqueue(taskId, "wiki", knowledgeId, queueWiki, message)) {
            return null;
        }
        log.info("Wiki 生成任务已提交: taskId={}, knowledgeId={}, docs={}",
                taskId, knowledgeId, docItems.size());
        return taskId;
    }

    private boolean enqueue(String taskId, String type, Long resourceId, String queue, Map<String, Object> message) {
        User user = UserContext.getUser();
        Long result = stringRedisTemplate.execute(ENQUEUE_TASK,
                List.of(TASK_KEY_PREFIX + taskId, latestKey(type, resourceId), queue),
                type, LocalDateTime.now().toString(), user == null ? "" : String.valueOf(user.getId()),
                String.valueOf(TASK_TTL_SECONDS), JSONUtil.toJsonStr(message), taskId, TASK_KEY_PREFIX);
        if (result == null) {
            throw new IllegalStateException("Redis did not return an enqueue result");
        }
        return result == 1L;
    }

    private String latestKey(String type, Long resourceId) {
        return LATEST_KEY_PREFIX + type + ":" + resourceId;
    }

    @Override
    public Map<Long, TaskProgressVO> getVectorizeProgress(List<Long> docIds) {
        if (docIds.isEmpty()) {
            return Map.of();
        }
        List<String> taskIds = stringRedisTemplate.opsForValue().multiGet(
                docIds.stream().map(id -> latestKey("vectorize", id)).toList());
        if (taskIds == null || taskIds.stream().allMatch(id -> id == null)) {
            return Map.of();
        }
        RedisSerializer<String> serializer = stringRedisTemplate.getStringSerializer();
        byte[][] fields = PROGRESS_FIELDS.stream().map(serializer::serialize).toArray(byte[][]::new);
        List<Object> snapshots = stringRedisTemplate.executePipelined((RedisCallback<Object>) connection -> {
            for (String taskId : taskIds) {
                if (taskId != null) {
                    connection.hashCommands().hMGet(serializer.serialize(TASK_KEY_PREFIX + taskId), fields);
                }
            }
            return null;
        });
        Map<Long, TaskProgressVO> progress = new HashMap<>();
        int snapshotIndex = 0;
        for (int i = 0; i < taskIds.size(); i++) {
            String taskId = taskIds.get(i);
            if (taskId != null) {
                TaskProgressVO task = toProgress(taskId, (List<?>) snapshots.get(snapshotIndex++));
                if (task != null) {
                    progress.put(docIds.get(i), task);
                }
            }
        }
        return progress;
    }

    @Override
    public TaskProgressVO getWikiProgress(Long knowledgeId) {
        String taskId = stringRedisTemplate.opsForValue().get(latestKey("wiki", knowledgeId));
        if (taskId == null) {
            return null;
        }
        return toProgress(taskId, stringRedisTemplate.opsForHash().multiGet(
                TASK_KEY_PREFIX + taskId, new ArrayList<>(PROGRESS_FIELDS)));
    }

    private TaskProgressVO toProgress(String taskId, List<?> fields) {
        if (fields.get(0) == null) {
            return null;
        }
        return new TaskProgressVO(taskId, (String) fields.get(0), (String) fields.get(1),
                parseCount(fields.get(2)), parseCount(fields.get(3)));
    }

    private Integer parseCount(Object count) {
        return count == null ? null : Integer.valueOf((String) count);
    }

    @Override
    public TaskVO getTask(String taskId) {
        Map<Object, Object> entries = stringRedisTemplate.opsForHash().entries(TASK_KEY_PREFIX + taskId);
        if (entries.isEmpty()) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "任务不存在或已过期");
        }
        // 归属校验：只能查当前登录用户的任务，防止枚举他人任务
        String taskUserId = (String) entries.get("user_id");
        User user = UserContext.getUser();
        if (taskUserId != null && !taskUserId.isEmpty()
                && (user == null || !taskUserId.equals(String.valueOf(user.getId())))) {
            throw new BusinessException(ErrorCode.NO_AUTH, "无权查看该任务");
        }
        TaskVO vo = new TaskVO();
        vo.setTaskId(taskId);
        vo.setType((String) entries.get("type"));
        vo.setStatus((String) entries.get("status"));
        vo.setMessage((String) entries.get("message"));
        vo.setCreateTime((String) entries.get("create_time"));
        vo.setFinishTime((String) entries.get("finish_time"));
        return vo;
    }

    @Override
    public void completeVectorize(VectorizeCallbackRequest request) {
        if (request == null || request.getDocId() == null || request.getStatus() == null) {
            throw new BusinessException(ErrorCode.PARAMS_ERROR, "回调参数错误");
        }
        KnowledgeDoc doc = knowledgeDocMapper.selectById(request.getDocId());
        if (doc == null) {
            log.warn("向量化回调更新失败，文档不存在: docId={}", request.getDocId());
            return;
        }
        KnowledgeDoc update = new KnowledgeDoc();
        update.setId(doc.getId());
        update.setVectorStatus(request.getStatus());
        update.setErrorMsg(request.getErrorMsg());
        knowledgeDocMapper.updateById(update);
        log.info("向量化任务回写完成: docId={}, status={}", request.getDocId(), request.getStatus());
    }
}
