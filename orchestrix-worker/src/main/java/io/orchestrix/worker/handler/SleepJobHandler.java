package io.orchestrix.worker.handler;

import org.springframework.stereotype.Component;

import java.util.Map;

/** Built-in {@code sleep} job: waits {@code payload.millis}. Useful for load and cancellation checks. */
@Component
public class SleepJobHandler implements JobHandler {

    @Override
    public String type() {
        return "sleep";
    }

    @Override
    public Object execute(JobContext context) throws InterruptedException {
        long millis = context.payload().path("millis").asLong(-1);
        if (millis < 0) {
            throw new NonRetryableJobException("payload.millis must be a non-negative number");
        }
        Thread.sleep(millis);
        return Map.of("sleptMillis", millis);
    }
}
