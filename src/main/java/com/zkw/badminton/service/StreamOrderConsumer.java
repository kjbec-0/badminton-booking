package com.zkw.badminton.service;

import com.zkw.badminton.config.BookingProperties;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Range;
import org.springframework.data.redis.connection.stream.Consumer;
import org.springframework.data.redis.connection.stream.MapRecord;
import org.springframework.data.redis.connection.stream.PendingMessage;
import org.springframework.data.redis.connection.stream.PendingMessages;
import org.springframework.data.redis.connection.stream.ReadOffset;
import org.springframework.data.redis.connection.stream.StreamOffset;
import org.springframework.data.redis.connection.stream.StreamReadOptions;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;

import java.time.Duration;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Redis Stream 异步订单消费者：
 * 基于 XREADGROUP + XPENDING + XACK 实现至少一次投递与消费失败重放。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class StreamOrderConsumer {

    private final StringRedisTemplate stringRedisTemplate;
    private final OrderPersistenceService orderPersistenceService;
    private final BookingProperties properties;

    private final AtomicBoolean running = new AtomicBoolean(false);
    private ExecutorService executor;

    @PostConstruct
    public void start() {
        if (!properties.getStream().isEnabled()) {
            log.info("Booking Stream consumer is disabled by config");
            return;
        }
        running.set(true);
        executor = Executors.newSingleThreadExecutor(r -> {
            Thread t = new Thread(r, "booking-stream-consumer");
            t.setDaemon(true);
            return t;
        });
        executor.submit(this::consumeLoop);
    }

    @PreDestroy
    public void stop() {
        running.set(false);
        if (executor != null) {
            executor.shutdownNow();
        }
    }

    private void consumeLoop() {
        BookingProperties.StreamConfig cfg = properties.getStream();
        ensureConsumerGroup(cfg.getKey(), cfg.getGroup());
        Consumer consumer = Consumer.from(cfg.getGroup(), cfg.getConsumer());

        while (running.get() && !Thread.currentThread().isInterrupted()) {
            try {
                // 1. 正常拉取新消息：XREADGROUP ... STREAMS key >
                List<MapRecord<String, Object, Object>> messages = stringRedisTemplate.opsForStream().read(
                        consumer,
                        StreamReadOptions.empty().count(cfg.getBatchSize()).block(Duration.ofMillis(cfg.getBlockMs())),
                        StreamOffset.create(cfg.getKey(), ReadOffset.lastConsumed())
                );
                if (messages != null && !messages.isEmpty()) {
                    for (MapRecord<String, Object, Object> record : messages) {
                        processRecord(cfg, record);
                    }
                } else {
                    // 2. 空闲时扫描 XPENDING，重放之前处理失败或超时的消息
                    replayPending(cfg, consumer);
                }
            } catch (Exception e) {
                if (!running.get()) {
                    break;
                }
                log.warn("Stream consume error (will retry): {}", e.getMessage());
                sleepQuietly(1000);
                ensureConsumerGroup(cfg.getKey(), cfg.getGroup());
            }
        }
    }

    private void replayPending(BookingProperties.StreamConfig cfg, Consumer consumer) {
        PendingMessages pending = stringRedisTemplate.opsForStream().pending(
                cfg.getKey(), cfg.getGroup(), Range.unbounded(), cfg.getBatchSize()
        );
        if (pending == null || pending.isEmpty()) {
            return;
        }
        for (PendingMessage pm : pending) {
            if (pm.getElapsedTimeSinceLastDelivery().toMillis() < cfg.getPendingRetryMs()) {
                continue;
            }
            if (pm.getTotalDeliveryCount() >= cfg.getMaxDelivery()) {
                log.error("Stream message exceeded max delivery count ({}), acking dead recordId={}",
                        cfg.getMaxDelivery(), pm.getId());
                stringRedisTemplate.opsForStream().acknowledge(cfg.getKey(), cfg.getGroup(), pm.getId());
                continue;
            }
            // 读取指定 pending record 并重新处理
            List<MapRecord<String, Object, Object>> records = stringRedisTemplate.opsForStream().range(
                    cfg.getKey(),
                    Range.closed(pm.getId().getValue(), pm.getId().getValue())
            );
            if (records != null && !records.isEmpty()) {
                log.info("Replaying pending Stream message id={}, deliveryCount={}",
                        pm.getId(), pm.getTotalDeliveryCount());
                processRecord(cfg, records.get(0));
            }
        }
    }

    private void processRecord(BookingProperties.StreamConfig cfg, MapRecord<String, Object, Object> record) {
        Map<Object, Object> body = record.getValue();
        try {
            Long orderId = Long.valueOf(String.valueOf(body.get("orderId")));
            Long userId = Long.valueOf(String.valueOf(body.get("userId")));
            Long venueId = Long.valueOf(String.valueOf(body.get("venueId")));
            Integer courtNo = Integer.valueOf(String.valueOf(body.get("courtNo")));
            LocalDate slotDate = LocalDate.parse(String.valueOf(body.get("slotDate")));
            List<Long> slotIds = Arrays.stream(String.valueOf(body.get("slotIds")).split(","))
                    .map(String::trim)
                    .map(Long::valueOf)
                    .toList();

            boolean ok = orderPersistenceService.persistOrder(orderId, userId, venueId, courtNo, slotDate, slotIds);
            if (ok) {
                // 仅在 DB 事务提交成功后才执行 XACK
                stringRedisTemplate.opsForStream().acknowledge(cfg.getKey(), cfg.getGroup(), record.getId());
            }
        } catch (Exception e) {
            // 不执行 XACK，留在 PEL 中等待 XPENDING 重放
            log.error("Failed to process Stream record id={}, leaving in pending list", record.getId(), e);
        }
    }

    private void ensureConsumerGroup(String streamKey, String group) {
        try {
            byte[] keyBytes = streamKey.getBytes(StandardCharsets.UTF_8);
            stringRedisTemplate.execute((RedisCallback<String>) connection ->
                    connection.streamCommands().xGroupCreate(keyBytes, group, ReadOffset.from("0-0"), true)
            );
            log.info("Created Redis Stream consumer group={} on key={} (MKSTREAM)", group, streamKey);
        } catch (Exception e) {
            String msg = e.getMessage() == null ? "" : e.getMessage();
            if (!msg.contains("BUSYGROUP")) {
                log.warn("ensureConsumerGroup warning: {}", msg);
            }
        }
    }

    public Map<String, Object> pendingSummary() {
        BookingProperties.StreamConfig cfg = properties.getStream();
        try {
            var summary = stringRedisTemplate.opsForStream().pending(cfg.getKey(), cfg.getGroup());
            if (summary == null) {
                return Map.of("streamKey", cfg.getKey(), "group", cfg.getGroup(), "pendingCount", 0);
            }
            return Map.of(
                    "streamKey", cfg.getKey(),
                    "group", cfg.getGroup(),
                    "pendingCount", summary.getTotalPendingMessages(),
                    "minId", summary.minMessageId() == null ? "" : summary.minMessageId(),
                    "maxId", summary.maxMessageId() == null ? "" : summary.maxMessageId()
            );
        } catch (Exception e) {
            return Map.of("streamKey", cfg.getKey(), "group", cfg.getGroup(), "error", e.getMessage());
        }
    }

    private void sleepQuietly(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
