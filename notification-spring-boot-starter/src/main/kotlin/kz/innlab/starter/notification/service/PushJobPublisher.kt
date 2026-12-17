package kz.innlab.starter.notification.service

import kz.innlab.starter.config.AsyncConfig
import org.springframework.scheduling.annotation.Async

/**
 * Port between accepting a push request and delivering it. [NotificationService] saves the history
 * row, then publishes a [PushJob] here after the transaction commits.
 *
 * The default, [AsyncPushJobPublisher], runs the job on the starter's bounded executor in this
 * process. For heavy or bursty traffic, declare a bean of this type that sends the job to a
 * message broker instead, and consume it with a listener that calls [NotificationDispatcher.dispatch]:
 *
 * ```kotlin
 * @Bean
 * fun pushJobPublisher(rabbit: RabbitTemplate) =
 *     PushJobPublisher { rabbit.convertAndSend("push-jobs", it) }
 *
 * @RabbitListener(queues = ["push-jobs"])
 * fun onPushJob(job: PushJob) = notificationDispatcher.dispatch(job)
 * ```
 *
 * The broker then gives what the in-process executor cannot: jobs that survive a restart, retries
 * with backoff, and workers scaled apart from the API. Implementations must not block for long:
 * [publish] runs on the request thread, right after commit.
 */
fun interface PushJobPublisher {
    fun publish(job: PushJob)
}

/** In-process default: dispatches on the starter's bounded executor (`authStarterTaskExecutor`). */
// Open, not @Component: @Async needs a subclass proxy, and a stereotype would let a package scan
// register it where its dispatcher does not exist (no SMTP, say). Registered by the auto-configuration.
open class AsyncPushJobPublisher(
    private val notificationDispatcher: NotificationDispatcher
) : PushJobPublisher {

    @Async(AsyncConfig.STARTER_EXECUTOR)
    override fun publish(job: PushJob) {
        notificationDispatcher.dispatch(job)
    }
}
