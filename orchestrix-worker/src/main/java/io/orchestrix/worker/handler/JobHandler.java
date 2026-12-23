package io.orchestrix.worker.handler;

/**
 * Executes jobs of one type. Register an implementation as a Spring bean to add a job type.
 *
 * <p>Delivery is at-least-once, so an attempt may run again after a crash: handlers with side
 * effects should be idempotent, for example by keying on the job id. Handlers should also
 * respond to thread interruption, which signals cancellation or a timeout.</p>
 */
public interface JobHandler {

    /** The job {@code type} this handler executes. */
    String type();

    /**
     * @return a JSON-serializable result stored on the job, or null
     * @throws NonRetryableJobException if retrying can not help
     * @throws Exception                for any failure worth retrying
     */
    Object execute(JobContext context) throws Exception;
}
