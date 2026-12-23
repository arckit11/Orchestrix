package io.orchestrix.worker.handler;

import org.springframework.stereotype.Component;

/** Built-in {@code echo} job: returns its payload. Useful for checking a deployment. */
@Component
public class EchoJobHandler implements JobHandler {

    @Override
    public String type() {
        return "echo";
    }

    @Override
    public Object execute(JobContext context) {
        return context.payload();
    }
}
