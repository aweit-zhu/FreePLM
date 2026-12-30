package com.freeplm.webhook;

import com.freeplm.integration.ProgramClient;
import com.freeplm.integration.ProgramClient.ProgramException;
import com.freeplm.integration.ProgramProperties;
import com.freeplm.integration.ProgramService;
import com.freeplm.integration.WorkflowProgram.ProgramRequest;
import com.freeplm.webhook.DeliveryMapper.DeliveryRow;
import jakarta.annotation.PreDestroy;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** 在背景送出外部呼叫。連線期間不持有資料庫交易；與程式關卡使用不同的執行緒，互不影響。 */
@Component
class DeliveryWorker {

    private static final Logger log = LoggerFactory.getLogger(DeliveryWorker.class);
    private static final int THREADS = 4;

    private final DeliveryMapper mapper;
    private final DeliveryService service;
    private final ProgramClient client;
    private final ProgramService programs;
    private final ProgramProperties properties;
    private final ExecutorService executor = Executors.newFixedThreadPool(THREADS);
    private final Semaphore idle = new Semaphore(THREADS);

    DeliveryWorker(DeliveryMapper mapper, DeliveryService service, ProgramClient client, ProgramService programs,
            ProgramProperties properties) {
        this.mapper = mapper;
        this.service = service;
        this.client = client;
        this.programs = programs;
        this.properties = properties;
    }

    @PreDestroy
    void stop() {
        executor.shutdownNow();
    }

    @Scheduled(fixedDelayString = "${freeplm.program.poll-interval}")
    void poll() {
        while (idle.tryAcquire()) {
            Long id = null;
            try {
                id = mapper.claim();
                if (id != null) {
                    long deliveryId = id;
                    executor.execute(() -> {
                        try {
                            deliver(deliveryId);
                        } catch (RuntimeException e) {
                            // 紀錄沒有改變，會在延後的時間到期後重試
                            log.error("處理外部呼叫 {} 時發生錯誤", deliveryId, e);
                        } finally {
                            idle.release();
                        }
                    });
                }
            } finally {
                if (id == null) {
                    idle.release();
                }
            }
            if (id == null) {
                return;
            }
        }
    }

    private void deliver(long id) {
        DeliveryRow row = mapper.find(id);
        try {
            mapper.succeed(id, client.notify(row.endpointId(), new ProgramRequest(row.eventId(), row.formId(), mapper.findPayload(id))));
        } catch (ProgramException e) {
            if (Thread.currentThread().isInterrupted()) {
                // 系統停止中，重新啟動後接續
                return;
            }
            if (row.attempts() >= programs.endpoint(row.endpointId()).maxAttempts()) {
                service.fail(row, e.statusCode(), e.getMessage());
            } else {
                mapper.retry(id, e.statusCode(), e.getMessage(), properties.retryDelay().toMillis() << (row.attempts() - 1));
            }
        }
    }
}
