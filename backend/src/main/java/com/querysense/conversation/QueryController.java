package com.querysense.conversation;

import com.querysense.analytics.execution.ChartSuggestion;
import com.querysense.analytics.execution.QueryResult;
import com.querysense.orchestration.QueryOrchestrator.QueryMetrics;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Profile;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@Profile("!smoke")
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
@RequestMapping("/api/v1/queries")
@Tag(name = "Queries")
@SecurityRequirement(name = "bearerAuth")
class QueryController {
    private static final MediaType TEXT_CSV_UTF8 = new MediaType("text", "csv", StandardCharsets.UTF_8);
    private final ConversationService service;

    QueryController(ConversationService service) {
        this.service = service;
    }

    record QueryDetailResponse(UUID id, UUID conversationId, String status, String sql,
                               QueryResult result, List<String> assumptions,
                               QueryMetrics metrics, ChartSuggestion suggestedChart,
                               Instant createdAt) {}

    @GetMapping
    @Operation(summary = "List paginated query history owned by the authenticated user")
    ConversationService.QueryHistoryPage list(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(required = false) Integer size,
            @RequestParam(required = false) String search,
            @RequestParam(required = false) String status,
            @RequestParam(required = false) Instant from,
            @RequestParam(required = false) Instant to,
            @AuthenticationPrincipal Jwt principal) {
        return service.listQueries(UUID.fromString(principal.getSubject()),
                search, status, from, to, page, size);
    }

    @GetMapping("/{id}")
    @Operation(summary = "Get persisted query result snapshot and metadata")
    QueryDetailResponse get(@PathVariable UUID id, @AuthenticationPrincipal Jwt principal) {
        var detail = service.getQuery(id, UUID.fromString(principal.getSubject()));
        return new QueryDetailResponse(detail.id(), detail.conversationId(), detail.status(),
                detail.sql(), detail.result(), detail.assumptions(), detail.metrics(),
                detail.suggestedChart(), detail.createdAt());
    }

    @GetMapping("/{id}/export")
    @Operation(summary = "Export persisted query results as CSV with formula-injection protection")
    ResponseEntity<byte[]> exportCsv(@PathVariable UUID id, @AuthenticationPrincipal Jwt principal) {
        String csv = service.exportQueryCsv(id, UUID.fromString(principal.getSubject()));
        var headers = new HttpHeaders();
        headers.setContentType(TEXT_CSV_UTF8);
        headers.setContentDisposition(ContentDisposition.attachment()
                .filename("query-" + id + ".csv", StandardCharsets.UTF_8)
                .build());
        headers.setCacheControl("no-store");
        return ResponseEntity.ok().headers(headers).body(csv.getBytes(StandardCharsets.UTF_8));
    }
}
