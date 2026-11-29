package com.querysense.analytics.semantic;

import com.querysense.analytics.semantic.AnalyticsSchema.ColumnRef;
import com.querysense.analytics.semantic.SemanticDefinitions.Dimension;
import com.querysense.analytics.semantic.SemanticDefinitions.Metric;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.stream.Collectors;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Profile;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@Profile("!smoke")
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
@RequestMapping("/api/v1/schema")
@Tag(name = "Schema")
@SecurityRequirement(name = "bearerAuth")
class SchemaController {
    private static final String APPROVED_SCHEMA_NAME = "analytics";

    private final SchemaRegistryService registry;

    SchemaController(SchemaRegistryService registry) {
        this.registry = registry;
    }

    record ColumnResponse(String name, String dataType, Integer precision, Integer scale, boolean nullable) {}

    record TableResponse(String name, String schema, List<String> primaryKey, List<ColumnResponse> columns) {}

    record RelationshipResponse(String fromTable, String fromColumn, String toTable, String toColumn) {}

    record SchemaResponse(String version, String businessTimezone,
                          List<TableResponse> tables, List<RelationshipResponse> relationships) {}

    record MetricGlossaryItem(String id, String displayName, String description, String grain,
                              String calculationRule, List<String> operands, List<String> requiredFilters,
                              List<String> allowedDimensions, List<String> synonyms) {}

    record DimensionGlossaryItem(String id, String displayName, String description, String kind,
                                 String table, String column, List<String> synonyms) {}

    record GlossaryResponse(String version, String businessTimezone,
                            List<MetricGlossaryItem> metrics, List<DimensionGlossaryItem> dimensions) {}

    @GetMapping
    @Operation(summary = "Get approved analytics views, columns, and relationships")
    SchemaResponse schema() {
        var snap = registry.snapshot();
        var schema = snap.schema();
        var tables = schema.tables().values().stream()
                .sorted(Comparator.comparing(AnalyticsSchema.Table::name))
                .map(table -> new TableResponse(
                        table.name(),
                        APPROVED_SCHEMA_NAME,
                        table.primaryKey(),
                        table.columns().values().stream()
                                .sorted(Comparator.comparing(AnalyticsSchema.Column::name))
                                .map(col -> new ColumnResponse(
                                        col.name(),
                                        col.type().name(),
                                        col.precision(),
                                        col.scale(),
                                        col.nullable()))
                                .toList()))
                .toList();
        var relationships = schema.relationships().stream()
                .map(rel -> new RelationshipResponse(
                        rel.foreignKey().table(),
                        rel.foreignKey().column(),
                        rel.primaryKey().table(),
                        rel.primaryKey().column()))
                .toList();
        return new SchemaResponse(snap.version(), snap.businessTimezone().getId(),
                tables, relationships);
    }

    @GetMapping("/glossary")
    @Operation(summary = "Get approved business metrics and dimensions glossary")
    GlossaryResponse glossary() {
        var snap = registry.snapshot();
        var metricSynonyms = snap.metricSynonyms();
        var dimensionSynonyms = snap.dimensionSynonyms();

        var metrics = snap.metrics().values().stream()
                .sorted(Comparator.comparing(Metric::id))
                .map(metric -> new MetricGlossaryItem(
                        metric.id(),
                        humanizeId(metric.id()),
                        describeMetric(metric),
                        metric.grain(),
                        metric.calculation().rule(),
                        metric.operands().stream().map(ColumnRef::toString).toList(),
                        metric.requiredFilters().stream()
                                .map(filter -> filter.column() + " = " + filter.value())
                                .toList(),
                        metric.dimensions().stream().sorted().toList(),
                        metricSynonyms.getOrDefault(metric.id(), List.of())))
                .toList();

        var dimensions = snap.dimensions().values().stream()
                .sorted(Comparator.comparing(Dimension::id))
                .map(dimension -> new DimensionGlossaryItem(
                        dimension.id(),
                        humanizeId(dimension.id()),
                        describeDimension(dimension),
                        dimension.kind().name(),
                        dimension.column().table(),
                        dimension.column().column(),
                        dimensionSynonyms.getOrDefault(dimension.id(), List.of())))
                .toList();

        return new GlossaryResponse(snap.version(), snap.businessTimezone().getId(),
                metrics, dimensions);
    }

    private static String describeMetric(Metric metric) {
        String operands = metric.operands().stream()
                .map(ColumnRef::toString)
                .collect(Collectors.joining(", "));
        String filters = metric.requiredFilters().isEmpty()
                ? "no intrinsic filters"
                : "filtered by " + metric.requiredFilters().stream()
                        .map(filter -> filter.column() + " = " + filter.value())
                        .collect(Collectors.joining(" and "));
        return metric.calculation().rule() + " over " + operands
                + " at the analytics." + metric.grain() + " grain (" + filters + ").";
    }

    private static String describeDimension(Dimension dimension) {
        return "Groups results by " + dimension.column() + " (" + dimension.kind().name() + ").";
    }

    private static String humanizeId(String id) {
        return Arrays.stream(id.split("_"))
                .filter(part -> !part.isEmpty())
                .map(part -> part.substring(0, 1).toUpperCase(Locale.ROOT)
                        + part.substring(1).toLowerCase(Locale.ROOT))
                .collect(Collectors.joining(" "));
    }
}
