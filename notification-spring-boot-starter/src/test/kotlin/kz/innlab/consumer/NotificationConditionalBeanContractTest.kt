package kz.innlab.consumer

import kz.innlab.starter.config.AuthorizationRulesCustomizer
import kz.innlab.starter.notification.security.NotificationAuthorizationRules
import kz.innlab.starter.notification.security.NotificationProductionSafetyCheck
import kz.innlab.starter.notification.service.FirebasePushService
import kz.innlab.starter.notification.service.PushService
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

/**
 * The notification module's conditional beans, each asserted in both directions; the core's are
 * covered by `ConditionalBeanContractTest` in auth-spring-boot-starter.
 */
class NotificationConditionalBeanContractTest {

    @Test
    fun `firebase push service follows the firebase flag`() {
        consumerContextRunner("app.firebase.enabled=true")
            .withStubFirebaseApp()
            .run { assertThat(it).hasSingleBean(FirebasePushService::class.java) }

        consumerContextRunner("app.firebase.enabled=false")
            .run { assertThat(it).doesNotHaveBean(FirebasePushService::class.java) }
    }

    /**
     * With Firebase on, the console default must give way: two PushService beans let the
     * dispatcher's `pushService` parameter resolve by name to the console one, and push never
     * reached FCM.
     */
    @Test
    fun `with firebase enabled the only push service is firebase`() {
        consumerContextRunner("app.firebase.enabled=true")
            .withStubFirebaseApp()
            .run {
                assertThat(it.getBeanNamesForType(PushService::class.java)).hasSize(1)
                assertThat(it.getBean(PushService::class.java)).isInstanceOf(FirebasePushService::class.java)
            }
    }

    /**
     * SecurityConfig collects rules as ObjectProvider<AuthorizationRulesCustomizer>: without the
     * notification bean the chain still starts, and the admin-only mail and broadcast paths fall
     * through to public-paths.
     */
    @Test
    fun `notification authorization rules come with the notification module`() {
        consumerContextRunner().run {
            assertThat(it).hasSingleBean(NotificationAuthorizationRules::class.java)
            assertThat(it.getBeanNamesForType(AuthorizationRulesCustomizer::class.java))
                .containsExactly("notificationAuthorizationRules")
        }
        coreOnlyContextRunner().run {
            assertThat(it).hasNotFailed()
            assertThat(it).doesNotHaveBean(AuthorizationRulesCustomizer::class.java)
        }
    }

    @Test
    fun `notification production check follows the production profile`() {
        consumerContextRunner().inProduction("app.security.allow-console-fallbacks=true").run {
            assertThat(it).hasNotFailed()
            assertThat(it.getBeanNamesForType(NotificationProductionSafetyCheck::class.java))
                .containsExactly("notificationProductionSafetyCheck")
        }
        consumerContextRunner().run {
            assertThat(it).doesNotHaveBean(NotificationProductionSafetyCheck::class.java)
        }
    }

    @Test
    fun `console mail fails a production start only where the notification module is present`() {
        val waivers = arrayOf(
            "app.security.console-fallbacks.allow-sms=true",
            "app.security.console-fallbacks.allow-email=true"
        )
        consumerContextRunner().inProduction(*waivers).run {
            assertThat(it).hasFailed()
            assertThat(it.startupFailure).hasStackTraceContaining("MailService is the console fallback")
        }
        coreOnlyContextRunner().inProduction(*waivers).run {
            assertThat(it).hasNotFailed()
            assertThat(it).hasBean("productionSafetyGuard")
            assertThat(it).doesNotHaveBean(NotificationProductionSafetyCheck::class.java)
        }
    }
}

/** The broker seams of the notification module: a consumer's publisher replaces the in-process one. */
class NotificationJobPublisherOverrideTest {

    @Test
    fun `a consumer push job publisher replaces the async default`() {
        val consumerPublisher = kz.innlab.starter.notification.service.PushJobPublisher { }
        consumerContextRunner()
            .withBean("brokerPushJobPublisher", kz.innlab.starter.notification.service.PushJobPublisher::class.java, { consumerPublisher })
            .run {
                assertThat(it).hasSingleBean(kz.innlab.starter.notification.service.PushJobPublisher::class.java)
                assertThat(it).doesNotHaveBean(kz.innlab.starter.notification.service.AsyncPushJobPublisher::class.java)
            }
    }

    @Test
    fun `mail job publisher exists only with a mail transport and gives way to a consumer one`() {
        consumerContextRunner("app.mail.enabled=true")
            .run { assertThat(it).hasSingleBean(kz.innlab.starter.notification.service.AsyncMailJobPublisher::class.java) }
        consumerContextRunner("app.mail.external.base-url=http://127.0.0.1:1")
            .run { assertThat(it).hasSingleBean(kz.innlab.starter.notification.service.AsyncMailJobPublisher::class.java) }
        consumerContextRunner("app.mail.enabled=false")
            .run { assertThat(it).doesNotHaveBean(kz.innlab.starter.notification.service.MailJobPublisher::class.java) }

        val consumerPublisher = kz.innlab.starter.notification.service.MailJobPublisher { }
        consumerContextRunner("app.mail.enabled=true")
            .withBean("brokerMailJobPublisher", kz.innlab.starter.notification.service.MailJobPublisher::class.java, { consumerPublisher })
            .run {
                assertThat(it).hasSingleBean(kz.innlab.starter.notification.service.MailJobPublisher::class.java)
                assertThat(it.getBean(kz.innlab.starter.notification.service.SmtpMailService::class.java)).isNotNull
            }
    }

    /** The external HTTP service is tracked mail like SMTP: same dispatcher, publisher and history. */
    @Test
    fun `external mail goes through the dispatcher and the job publisher`() {
        val jobs = java.util.concurrent.CopyOnWriteArrayList<kz.innlab.starter.notification.service.MailJob>()
        consumerContextRunner("app.mail.external.base-url=http://127.0.0.1:1", "app.mail.enabled=true")
            .withBean("brokerMailJobPublisher", kz.innlab.starter.notification.service.MailJobPublisher::class.java, {
                kz.innlab.starter.notification.service.MailJobPublisher { jobs += it }
            })
            .run {
                assertThat(it).hasNotFailed()
                assertThat(it.getBean(kz.innlab.starter.notification.service.MailService::class.java))
                    .isInstanceOf(kz.innlab.starter.notification.service.ExternalMailService::class.java)
                assertThat(it).hasSingleBean(kz.innlab.starter.notification.service.MailTransport::class.java)
                assertThat(it).doesNotHaveBean(kz.innlab.starter.notification.service.SmtpMailService::class.java)
                assertThat(it.getBean("mailDispatcher")).isInstanceOf(kz.innlab.starter.notification.service.MailDispatcher::class.java)

                val id = it.getBean(kz.innlab.starter.notification.service.MailService::class.java)
                    .sendEmail(java.util.UUID.randomUUID(), "user@example.com", "Subject", "text")
                assertThat(jobs.map { job -> job.historyId }).containsExactly(id)
            }
    }
}

/** The inbox port: a consumer's reader replaces the IMAP default, and the mail API reads through it. */
class MailboxReaderOverrideTest {

    private class ConsumerMailboxReader : kz.innlab.starter.notification.service.MailboxReader {
        override fun listInbox(offset: Int, size: Int, unreadOnly: Boolean) =
            kz.innlab.starter.notification.service.InboxPage(emptyList(), 42, offset, size)
        override fun getMessage(messageNumber: Int) = throw UnsupportedOperationException()
        override fun markRead(messageNumber: Int) = Unit
        override fun markUnread(messageNumber: Int) = Unit
    }

    @Test
    fun `a consumer mailbox reader replaces the imap default and serves the inbox endpoint`() {
        val reader = ConsumerMailboxReader()
        consumerContextRunner()
            .withBean("graphMailboxReader", kz.innlab.starter.notification.service.MailboxReader::class.java, { reader })
            .run { context ->
                assertThat(context).hasSingleBean(kz.innlab.starter.notification.service.MailboxReader::class.java)
                assertThat(context).doesNotHaveBean(kz.innlab.starter.notification.service.ImapService::class.java)

                val controller = context.getBean(kz.innlab.starter.notification.controller.MailController::class.java)
                val jwt = org.springframework.security.oauth2.jwt.Jwt.withTokenValue("t").header("alg", "none")
                    .subject(java.util.UUID.randomUUID().toString()).build()
                // The handler is @PreAuthorize(ADMIN): call it as an admin.
                org.springframework.security.core.context.SecurityContextHolder.getContext().authentication =
                    org.springframework.security.authentication.TestingAuthenticationToken("admin", null, "ROLE_ADMIN")
                try {
                    assertThat(controller.listInbox(0, 20, false, jwt).body!!.total).isEqualTo(42)
                } finally {
                    org.springframework.security.core.context.SecurityContextHolder.clearContext()
                }
            }
    }
}
