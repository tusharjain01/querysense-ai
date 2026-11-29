package com.querysense.conversation;

import com.querysense.analytics.clarification.ClarificationQuestion;
import com.querysense.analytics.execution.ChartSuggestion;
import com.querysense.analytics.execution.QueryResult;
import com.querysense.common.web.ApiException;
import com.querysense.common.web.ErrorCode;
import com.querysense.orchestration.QueryOrchestrator.QueryMetrics;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@Profile("!smoke")
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
@RequestMapping("/api/v1/conversations")
@Tag(name = "Conversations")
@SecurityRequirement(name = "bearerAuth")
class ConversationController {
    private final ConversationService service;

    ConversationController(ConversationService service) {
        this.service = service;
    }

    // ── Request/Response DTOs ─────────────────────────────────────────────

    record CreateConversationRequest(@NotBlank @Size(max = 200) String title) {}
    record RenameConversationRequest(@NotBlank @Size(max = 200) String title,
                                     @NotNull @Min(0) Long expectedVersion) {}
    record SendMessageRequest(@NotBlank @Size(max = 8000) String content,
                              @NotNull @Min(0) Long expectedVersion) {}

    record ConversationResponse(UUID id, String title, long version, ConversationState status,
                                Instant createdAt, Instant updatedAt) {}
    record MessageResponse(UUID id, UUID turnId, String role, String content,
                           String responseType, Instant createdAt) {}
    record SendMessageResponse(MessageResponse userMessage, MessageResponse assistantMessage,
                               ConversationResponse conversation,
                               ClarificationQuestion clarification,
                               UUID queryId, String sql, QueryResult result,
                               java.util.List<String> assumptions,
                               QueryMetrics metrics, ChartSuggestion suggestedChart) {}
    record ConversationListResponse(java.util.List<ConversationSummaryResponse> conversations,
                                    boolean hasMore) {}
    record ConversationSummaryResponse(UUID id, String title, long version, ConversationState status,
                                       Instant createdAt, Instant updatedAt) {}
    record MessageListResponse(java.util.List<MessageResponse> messages, boolean hasMore) {}

    // ── Endpoints ─────────────────────────────────────────────────────────

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "Create a conversation")
    ConversationResponse create(@Valid @RequestBody CreateConversationRequest request,
                                @AuthenticationPrincipal Jwt principal) {
        var result = service.create(userId(principal), request.title());
        return toResponse(result);
    }

    @GetMapping
    @Operation(summary = "List conversations")
    ConversationListResponse list(@AuthenticationPrincipal Jwt principal,
                                  @RequestParam(required = false) Instant beforeUpdatedAt,
                                  @RequestParam(required = false) UUID beforeId,
                                  @RequestParam(required = false) Integer size) {
        var page = service.list(userId(principal), beforeUpdatedAt, beforeId, size);
        var summaries = page.content().stream().map(s -> new ConversationSummaryResponse(
                s.id(), s.title(), s.version(), s.state(), s.createdAt(), s.updatedAt()
        )).toList();
        return new ConversationListResponse(summaries, page.hasMore());
    }

    @GetMapping("/{id}")
    @Operation(summary = "Get conversation details")
    ConversationResponse get(@PathVariable UUID id, @AuthenticationPrincipal Jwt principal) {
        return toResponse(service.get(id, userId(principal)));
    }

    @PatchMapping("/{id}")
    @Operation(summary = "Rename a conversation")
    ConversationResponse rename(@PathVariable UUID id,
                                @Valid @RequestBody RenameConversationRequest request,
                                @AuthenticationPrincipal Jwt principal) {
        return toResponse(service.rename(id, userId(principal),
                request.title(), request.expectedVersion()));
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(summary = "Soft-delete a conversation")
    void delete(@PathVariable UUID id, @AuthenticationPrincipal Jwt principal) {
        service.delete(id, userId(principal));
    }

    @PostMapping("/{id}/messages")
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "Send a message in a conversation")
    SendMessageResponse sendMessage(@PathVariable UUID id,
                                    @Valid @RequestBody SendMessageRequest request,
                                    @RequestHeader(name = "Idempotency-Key", required = false)
                                    String idempotencyKeyHeader,
                                    @AuthenticationPrincipal Jwt principal) {
        UUID idempotencyKey = parseIdempotencyKey(idempotencyKeyHeader);
        var result = service.sendMessage(id, userId(principal), request.content(),
                idempotencyKey, request.expectedVersion());
        return new SendMessageResponse(
                toMessageResponse(result.userMessage()),
                toMessageResponse(result.assistantMessage()),
                toResponse(result.conversation()),
                result.clarification(),
                result.queryId(),
                result.sql(),
                result.result(),
                result.assumptions(),
                result.metrics(),
                result.suggestedChart());
    }

    @GetMapping("/{id}/messages")
    @Operation(summary = "List messages in a conversation")
    MessageListResponse listMessages(@PathVariable UUID id,
                                     @AuthenticationPrincipal Jwt principal,
                                     @RequestParam(required = false) Instant afterCreatedAt,
                                     @RequestParam(required = false) UUID afterId,
                                     @RequestParam(required = false) Integer size) {
        var page = service.listMessages(id, userId(principal), afterCreatedAt, afterId, size);
        var messages = page.content().stream()
                .map(ConversationController::toMessageResponse).toList();
        return new MessageListResponse(messages, page.hasMore());
    }

    // ── Helpers ───────────────────────────────────────────────────────────

    private static UUID userId(Jwt principal) {
        return UUID.fromString(principal.getSubject());
    }

    private static UUID parseIdempotencyKey(String header) {
        if (header == null || header.isBlank()) return null;
        try {
            return UUID.fromString(header.trim());
        } catch (IllegalArgumentException exception) {
            throw new ApiException(ErrorCode.INVALID_REQUEST);
        }
    }

    private static ConversationResponse toResponse(ConversationService.ConversationDetail detail) {
        return new ConversationResponse(detail.id(), detail.title(), detail.version(),
                detail.state(), detail.createdAt(), detail.updatedAt());
    }

    private static MessageResponse toMessageResponse(ConversationService.MessageDetail detail) {
        if (detail == null) return null;
        return new MessageResponse(detail.id(), detail.turnId(), detail.role(),
                detail.content(), detail.responseType(), detail.createdAt());
    }
}
