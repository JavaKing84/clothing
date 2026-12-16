package com.yilian.clothing.infrastructure.mq;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.yilian.clothing.application.service.TryOnAppService;
import com.yilian.clothing.domain.repository.TryOnRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * AI 试衣异步任务消费者（RabbitMQ）。
 *
 * <p>并发度 2–4：多人同时发起试衣时由队列削峰并异步生成，不阻塞 Tomcat 请求线程。</p>
 */
@Component
public class TryOnWorkerListener {

    private static final Logger log = LoggerFactory.getLogger(TryOnWorkerListener.class);

    private final ObjectMapper objectMapper;
    private final TryOnAppService tryOnAppService;
    private final TryOnRepository tryOnRepository;

    public TryOnWorkerListener(ObjectMapper objectMapper, TryOnAppService tryOnAppService,
                               TryOnRepository tryOnRepository) {
        this.objectMapper = objectMapper;
        this.tryOnAppService = tryOnAppService;
        this.tryOnRepository = tryOnRepository;
    }

    @RabbitListener(queues = RabbitConfig.QUEUE_TRYON, concurrency = "2-4")
    public void onMessage(Message message) {
        try {
            JsonNode root = PayloadReader.read(objectMapper, message.getBody());
            long taskId = root.path("taskId").asLong(0);
            if (taskId <= 0) {
                log.warn("试衣消息缺少 taskId，忽略 payload={}", new String(message.getBody()));
                return;
            }
            tryOnAppService.processTask(taskId);
        } catch (RuntimeException e) {
            log.error("试衣消费者处理异常 payload={}", new String(message.getBody()), e);
            throw e;
        } catch (Exception e) {
            log.error("试衣消息解析异常 payload={}", new String(message.getBody()), e);
            throw new IllegalStateException("试衣消息解析失败", e);
        }
    }

    /** 兜底清扫：消费者宕机导致卡在 RUNNING 超过 5 分钟的任务标为 FAILED。 */
    @Scheduled(fixedDelay = 60000, initialDelay = 30000)
    public void cleanupStuck() {
        int cleaned = tryOnRepository.failStuckRunning(5);
        if (cleaned > 0) {
            log.warn("清理超时试衣任务 {} 条", cleaned);
        }
    }
}
