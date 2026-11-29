package com.agent.rag.controller;

import cn.hutool.json.JSONUtil;
import com.agent.rag.entity.KnowledgeDoc;
import com.agent.rag.mapper.KnowledgeDocMapper;
import com.agent.rag.service.KnowledgeService;
import com.agent.rag.service.impl.TaskServiceImpl;
import com.agent.rag.service.impl.WikiServiceImpl;
import com.agent.rag.storage.FileStorageService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class WikiGenerationDeduplicationTest {

    private final String queue = "test:wiki:queue:" + UUID.randomUUID();
    private final long knowledgeId = UUID.randomUUID().getMostSignificantBits() & Long.MAX_VALUE;
    private LettuceConnectionFactory connectionFactory;
    private StringRedisTemplate redis;
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        RedisStandaloneConfiguration config = new RedisStandaloneConfiguration("127.0.0.1", 6379);
        config.setDatabase(15);
        connectionFactory = new LettuceConnectionFactory(config);
        connectionFactory.afterPropertiesSet();
        redis = new StringRedisTemplate(connectionFactory);

        KnowledgeDoc doc = new KnowledgeDoc();
        doc.setId(1L);
        doc.setName("guide.md");
        doc.setFileUrl("/data/files/guide.md");
        KnowledgeDocMapper docs = mock(KnowledgeDocMapper.class);
        when(docs.selectList(any())).thenReturn(List.of(doc));
        FileStorageService storage = mock(FileStorageService.class);
        when(storage.presignedUrl(doc.getFileUrl(), 7200)).thenReturn(doc.getFileUrl());

        TaskServiceImpl tasks = new TaskServiceImpl();
        ReflectionTestUtils.setField(tasks, "stringRedisTemplate", redis);
        ReflectionTestUtils.setField(tasks, "fileStorageService", storage);
        ReflectionTestUtils.setField(tasks, "queueWiki", queue);
        WikiServiceImpl wiki = new WikiServiceImpl();
        ReflectionTestUtils.setField(wiki, "knowledgeService", mock(KnowledgeService.class));
        ReflectionTestUtils.setField(wiki, "knowledgeDocMapper", docs);
        ReflectionTestUtils.setField(wiki, "taskService", tasks);
        WikiController controller = new WikiController();
        ReflectionTestUtils.setField(controller, "wikiService", wiki);
        mockMvc = MockMvcBuilders.standaloneSetup(controller).build();
    }

    @AfterEach
    void cleanUp() {
        try {
            for (String message : redis.opsForList().range(queue, 0, -1)) {
                redis.delete("xzh:task:" + JSONUtil.parseObj(message).getStr("task_id"));
            }
            redis.delete(List.of(queue, "xzh:task:latest:wiki:" + knowledgeId,
                    "xzh:task:latest:wiki:" + (knowledgeId - 1)));
        } finally {
            connectionFactory.destroy();
        }
    }

    @Test
    void concurrentRequestsEnqueueOnlyOneTaskForTheSameKnowledgeBase() throws Exception {
        ExecutorService executor = Executors.newFixedThreadPool(2);
        CyclicBarrier start = new CyclicBarrier(2);
        try {
            var first = executor.submit(() -> submitTogether(start));
            var second = executor.submit(() -> submitTogether(start));
            List<Integer> statuses = List.of(first.get(10, TimeUnit.SECONDS), second.get(10, TimeUnit.SECONDS));
            assertEquals(List.of(200, 409), statuses.stream().sorted().toList());
            assertEquals(1L, redis.opsForList().size(queue));
            submit(knowledgeId - 1).andExpect(status().isOk());
            assertEquals(2L, redis.opsForList().size(queue));
        } finally {
            executor.shutdownNow();
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"SUCCESS", "FAILED"})
    void processingBlocksDuplicatesAndTerminalStatusAllowsNewTask(String terminalStatus) throws Exception {
        String first = taskId(submit(knowledgeId).andExpect(status().isOk()).andReturn());
        String taskKey = "xzh:task:" + first;
        redis.opsForHash().put(taskKey, "status", "PROCESSING");
        submit(knowledgeId).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value(409));
        assertEquals(1L, redis.opsForList().size(queue));

        redis.opsForHash().put(taskKey, "status", terminalStatus);
        String second = taskId(submit(knowledgeId).andExpect(status().isOk()).andReturn());
        assertNotEquals(first, second);
        assertEquals(2L, redis.opsForList().size(queue));
    }

    private int submitTogether(CyclicBarrier start) throws Exception {
        start.await(5, TimeUnit.SECONDS);
        return submit(knowledgeId).andReturn().getResponse().getStatus();
    }

    private ResultActions submit(long id) throws Exception {
        return mockMvc.perform(post("/knowledge/{id}/wiki/generate", id));
    }

    private String taskId(MvcResult result) throws Exception {
        return JSONUtil.parseObj(result.getResponse().getContentAsString()).getStr("data");
    }
}
