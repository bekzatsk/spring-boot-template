package kz.innlab.consumer

import kz.innlab.starter.authentication.controller.TelegramWebhookController
import kz.innlab.starter.authentication.dto.TelegramUpdate
import kz.innlab.starter.authentication.dto.TelegramVerifyError
import kz.innlab.starter.authentication.repository.TelegramAuthSessionRepository
import kz.innlab.starter.authentication.service.AuthTokenIssuer
import kz.innlab.starter.authentication.service.TelegramAuthMessages
import kz.innlab.starter.authentication.service.TelegramAuthService
import kz.innlab.starter.authentication.service.TelegramBotConversation
import kz.innlab.starter.authentication.service.TelegramBotMessages
import kz.innlab.starter.authentication.service.TelegramBotService
import kz.innlab.starter.authentication.service.VerificationCodeService
import kz.innlab.starter.config.TelegramAuthProperties
import kz.innlab.starter.shared.transaction.AfterCommitRunner
import kz.innlab.starter.user.service.UserService
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.boot.test.context.runner.WebApplicationContextRunner
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import tools.jackson.databind.json.JsonMapper

/**
 * The bot dialog is its own bean, [TelegramBotConversation]: the webhook controller talks to it,
 * not to [TelegramAuthService], so a consumer replaces the dialog without touching the login.
 */
class TelegramBotConversationContractTest {

    private val chatId = 4242L
    private val telegramUserId = 777L

    /** A consumer's own dialog. Records instead of answering; a Mockito mock would be lost behind the transaction proxy. */
    class RecordingConversation(
        sessionRepository: TelegramAuthSessionRepository,
        telegramBotService: TelegramBotService,
        userService: UserService,
        verificationCodeService: VerificationCodeService,
        afterCommitRunner: AfterCommitRunner,
        messages: TelegramBotMessages,
        telegramProperties: TelegramAuthProperties
    ) : TelegramBotConversation(
        sessionRepository, telegramBotService, userService, verificationCodeService,
        afterCommitRunner, messages, telegramProperties
    ) {
        val calls = mutableListOf<String>()

        override fun handleWebhookStart(sessionId: String, telegramUserId: Long, telegramUsername: String?, chatId: Long) {
            calls += "start $sessionId $telegramUserId $telegramUsername $chatId"
        }

        override fun handleWebhookContact(telegramUserId: Long, chatId: Long, contactUserId: Long?, rawPhone: String?) {
            calls += "contact $telegramUserId $chatId $contactUserId $rawPhone"
        }

        override fun handleWebhookText(telegramUserId: Long, chatId: Long) {
            calls += "text $telegramUserId $chatId"
        }

        override fun handleWebhookDefault(chatId: Long) {
            calls += "default $chatId"
        }

        override fun handleWebhookHelp(chatId: Long) {
            calls += "help $chatId"
        }
    }

    @Configuration(proxyBeanMethods = false)
    class ConsumerConversation {
        @Bean
        fun telegramBotConversation(
            sessionRepository: TelegramAuthSessionRepository,
            telegramBotService: TelegramBotService,
            userService: UserService,
            verificationCodeService: VerificationCodeService,
            afterCommitRunner: AfterCommitRunner,
            messages: TelegramBotMessages,
            telegramProperties: TelegramAuthProperties
        ): TelegramBotConversation = RecordingConversation(
            sessionRepository, telegramBotService, userService, verificationCodeService,
            afterCommitRunner, messages, telegramProperties
        )
    }

    /** Built by hand the way it was before the split: its deprecated webhook methods reach a dialog of its own. */
    @Configuration(proxyBeanMethods = false)
    class HandBuiltAuthService {
        @Bean
        fun telegramAuthService(
            sessionRepository: TelegramAuthSessionRepository,
            telegramBotService: TelegramBotService,
            userService: UserService,
            authTokenIssuer: AuthTokenIssuer,
            verificationCodeService: VerificationCodeService,
            afterCommitRunner: AfterCommitRunner,
            messages: TelegramBotMessages,
            telegramProperties: TelegramAuthProperties
        ): TelegramAuthService = TelegramAuthService(
            sessionRepository, telegramBotService, userService, authTokenIssuer,
            verificationCodeService, afterCommitRunner, messages, telegramProperties
        )
    }

    private fun withConsumerConversation(): WebApplicationContextRunner =
        consumerContextRunner().withUserConfiguration(ConsumerConversation::class.java)

    private fun calls(conversation: TelegramBotConversation): List<String> {
        val target = (conversation as? org.springframework.aop.framework.Advised)?.targetSource?.target ?: conversation
        return (target as RecordingConversation).calls
    }

    private fun update(json: String) = JsonMapper.builder().build().readValue(
        """{"update_id": 1, "message": {"message_id": 1, $json,
            "from": {"id": $telegramUserId, "username": "u"}, "chat": {"id": $chatId}}}""",
        TelegramUpdate::class.java
    )

    @Test
    fun `the webhook controller hands updates to the bot conversation bean`() {
        // With a hand-built TelegramAuthService the bean is reached only if the controller calls it itself.
        withConsumerConversation().withUserConfiguration(HandBuiltAuthService::class.java).run { context ->
            val controller = context.getBean(TelegramWebhookController::class.java)
            controller.handleWebhook(update(""""text": "/help""""), "test-secret")
            controller.handleWebhook(update(""""text": "/start abc""""), "test-secret")
            controller.handleWebhook(update(""""text": "/start""""), "test-secret")
            controller.handleWebhook(update(""""text": "hello""""), "test-secret")
            controller.handleWebhook(
                update(""""contact": {"user_id": $telegramUserId, "phone_number": "77011234567"}"""), "test-secret"
            )

            assertThat(calls(context.getBean(TelegramBotConversation::class.java))).containsExactly(
                "help $chatId",
                "start abc $telegramUserId u $chatId",
                "default $chatId",
                "text $telegramUserId $chatId",
                "contact $telegramUserId $chatId $telegramUserId 77011234567"
            )
        }
    }

    @Test
    @Suppress("DEPRECATION")
    fun `the deprecated webhook methods of TelegramAuthService delegate to the conversation bean`() {
        withConsumerConversation().run { context ->
            val service = context.getBean(TelegramAuthService::class.java)
            service.handleWebhookStart("abc", telegramUserId, "u", chatId)
            service.handleWebhookContact(telegramUserId, chatId, telegramUserId, "77011234567")
            service.handleWebhookText(telegramUserId, chatId)
            service.handleWebhookDefault(chatId)
            service.handleWebhookHelp(chatId)

            assertThat(calls(context.getBean(TelegramBotConversation::class.java))).containsExactly(
                "start abc $telegramUserId u $chatId",
                "contact $telegramUserId $chatId $telegramUserId 77011234567",
                "text $telegramUserId $chatId",
                "default $chatId",
                "help $chatId"
            )
        }
    }

    @Test
    fun `verify answers carry the text of a consumer's TelegramAuthMessages bean`() {
        val messages = object : TelegramAuthMessages {
            override fun verifyError(error: TelegramVerifyError): String = "custom ${error.name}"
            override fun codeResent(): String = "custom resent"
        }
        consumerContextRunner()
            .withBean("telegramAuthMessages", TelegramAuthMessages::class.java, { messages })
            .run { context ->
                val response = context.getBean(TelegramAuthService::class.java).verifyCode("no-such-session", "123456")

                assertThat(response.error).isEqualTo(TelegramVerifyError.INVALID_SESSION)
                assertThat(response.message).isEqualTo("custom INVALID_SESSION")
            }
    }

    @Test
    fun `verify errors map to their HTTP status`() {
        assertThat(TelegramVerifyError.entries.associateWith { it.status.value() }).isEqualTo(
            mapOf(
                TelegramVerifyError.INVALID_SESSION to 400,
                TelegramVerifyError.SESSION_EXPIRED to 400,
                TelegramVerifyError.ALREADY_VERIFIED to 400,
                TelegramVerifyError.CODE_NOT_SENT to 400,
                TelegramVerifyError.INVALID_CODE to 400,
                TelegramVerifyError.MAX_ATTEMPTS to 429
            )
        )
    }
}
