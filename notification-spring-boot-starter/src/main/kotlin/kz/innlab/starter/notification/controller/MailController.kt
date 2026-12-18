package kz.innlab.starter.notification.controller

import org.springframework.security.access.prepost.PreAuthorize
import io.swagger.v3.oas.annotations.Parameter
import io.swagger.v3.oas.annotations.tags.Tag
import jakarta.validation.Valid
import kz.innlab.starter.notification.dto.EmailMessageResponse
import kz.innlab.starter.notification.dto.InboxPageResponse
import kz.innlab.starter.notification.dto.MailSendResponse
import kz.innlab.starter.notification.dto.MailHistoryResponse
import kz.innlab.starter.notification.dto.SendEmailRequest
import kz.innlab.starter.notification.service.EmailAttachment
import kz.innlab.starter.notification.service.InboundHtmlSanitizer
import kz.innlab.starter.notification.service.MailHistoryService
import kz.innlab.starter.notification.service.MailService
import kz.innlab.starter.notification.service.MailboxReader
import org.springframework.http.ResponseEntity
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.security.oauth2.jwt.Jwt
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RequestPart
import org.springframework.web.bind.annotation.RestController
import org.springframework.web.multipart.MultipartFile
import java.util.UUID

@RestController
@Tag(name = "Email", description = "Send emails via SMTP, read inbox via IMAP, mail history")
@RequestMapping("/api/v1/mail")
class MailController(
    private val mailService: MailService,
    private val mailboxReader: MailboxReader,
    private val mailHistoryService: MailHistoryService
) {

    // --- Send email ---
    // The quota and attachment caps (MailSendPolicy) are applied by the mail service itself, so a
    // call that does not come through here is held to them too.

    @PreAuthorize("hasRole('ADMIN')")
    @PostMapping("/send")
    fun sendEmail(
        @Valid @RequestBody request: SendEmailRequest,
        @Parameter(hidden = true) @AuthenticationPrincipal jwt: Jwt
    ): ResponseEntity<MailSendResponse> {
        val userId = UUID.fromString(jwt.subject)
        val mailId = mailService.sendEmail(
            userId = userId,
            to = request.to,
            subject = request.subject,
            textBody = request.textBody,
            htmlBody = request.htmlBody
        )
        return ResponseEntity.accepted().body(MailSendResponse(mailId))
    }

    @PreAuthorize("hasRole('ADMIN')")
    @PostMapping("/send/with-attachments")
    fun sendEmailWithAttachments(
        @Valid @RequestPart("email") request: SendEmailRequest,
        @RequestPart("files") files: List<MultipartFile>,
        @Parameter(hidden = true) @AuthenticationPrincipal jwt: Jwt
    ): ResponseEntity<MailSendResponse> {
        val userId = UUID.fromString(jwt.subject)
        // A client error, not a 500: the configured mail service cannot carry attachments. The
        // message names no setting — the caller cannot change the server's configuration. Checked
        // before the service is called, so the refusal is not charged to the sender's quota.
        if (files.isNotEmpty() && !mailService.supportsAttachments) {
            throw IllegalArgumentException("Attachments cannot be sent by this application")
        }
        val attachments = files.map { file ->
            EmailAttachment(
                filename = file.originalFilename ?: "attachment",
                contentType = file.contentType ?: "application/octet-stream",
                bytes = file.bytes
            )
        }
        val mailId = mailService.sendEmail(
            userId = userId,
            to = request.to,
            subject = request.subject,
            textBody = request.textBody,
            htmlBody = request.htmlBody,
            attachments = attachments
        )
        return ResponseEntity.accepted().body(MailSendResponse(mailId))
    }

    // --- IMAP inbox ---

    @PreAuthorize("hasRole('ADMIN')")
    @GetMapping("/inbox")
    fun listInbox(
        @RequestParam(defaultValue = "0") offset: Int,
        @RequestParam(defaultValue = "20") size: Int,
        @RequestParam(defaultValue = "false") unreadOnly: Boolean,
        @Parameter(hidden = true) @AuthenticationPrincipal jwt: Jwt
    ): ResponseEntity<InboxPageResponse> {
        val page = mailboxReader.listInbox(offset, size.coerceIn(1, 100), unreadOnly)
        return ResponseEntity.ok(InboxPageResponse.from(page))
    }

    @PreAuthorize("hasRole('ADMIN')")
    @GetMapping("/inbox/{messageNumber}")
    fun getMessage(
        @PathVariable messageNumber: Int,
        @Parameter(hidden = true) @AuthenticationPrincipal jwt: Jwt
    ): ResponseEntity<EmailMessageResponse> {
        val msg = mailboxReader.getMessage(messageNumber)
        // Cleaned here as well as in ImapService: a consumer's MailboxReader may return the HTML of
        // an outside sender as it came, and this endpoint must never pass it on uncleaned.
        val clean = msg.copy(htmlBody = msg.htmlBody?.let(InboundHtmlSanitizer::sanitize))
        return ResponseEntity.ok(EmailMessageResponse.from(clean))
    }

    @PreAuthorize("hasRole('ADMIN')")
    @PutMapping("/inbox/{messageNumber}/read")
    fun markRead(
        @PathVariable messageNumber: Int,
        @Parameter(hidden = true) @AuthenticationPrincipal jwt: Jwt
    ): ResponseEntity<Void> {
        mailboxReader.markRead(messageNumber)
        return ResponseEntity.ok().build()
    }

    @PreAuthorize("hasRole('ADMIN')")
    @DeleteMapping("/inbox/{messageNumber}/read")
    fun markUnread(
        @PathVariable messageNumber: Int,
        @Parameter(hidden = true) @AuthenticationPrincipal jwt: Jwt
    ): ResponseEntity<Void> {
        mailboxReader.markUnread(messageNumber)
        return ResponseEntity.ok().build()
    }

    // --- Mail history ---

    @GetMapping("/history")
    fun getHistory(
        @RequestParam(required = false) cursor: UUID?,
        @RequestParam(defaultValue = "20") size: Int,
        @Parameter(hidden = true) @AuthenticationPrincipal jwt: Jwt
    ): ResponseEntity<List<MailHistoryResponse>> {
        val userId = UUID.fromString(jwt.subject)
        val history = mailHistoryService.getHistory(userId, cursor, size.coerceIn(1, 100))
        return ResponseEntity.ok(history.map { MailHistoryResponse.from(it) })
    }
}
