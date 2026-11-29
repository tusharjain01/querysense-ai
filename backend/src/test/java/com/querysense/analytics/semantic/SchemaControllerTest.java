package com.querysense.analytics.semantic;

import com.querysense.analytics.semantic.AnalyticsSchema.Column;
import com.querysense.analytics.semantic.AnalyticsSchema.ColumnRef;
import com.querysense.analytics.semantic.AnalyticsSchema.DataType;
import com.querysense.analytics.semantic.AnalyticsSchema.Relationship;
import com.querysense.analytics.semantic.AnalyticsSchema.Table;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class SchemaControllerTest {

    @Test
    void returnsApprovedSchemaTablesRelationshipsAndGlossary() {
        SchemaRegistryService registry = mock(SchemaRegistryService.class);
        var orders = new Table("orders", Map.of(
                "order_id", new Column("order_id", DataType.BIGINT, null, null, false),
                "customer_id", new Column("customer_id", DataType.BIGINT, null, null, false),
                "total_amount", new Column("total_amount", DataType.NUMERIC, 12, 2, false)),
                List.of("order_id"));
        var customers = new Table("customers", Map.of(
                "customer_id", new Column("customer_id", DataType.BIGINT, null, null, false),
                "city", new Column("city", DataType.TEXT, null, null, true)),
                List.of("customer_id"));
        var rel = new Relationship(new ColumnRef("orders", "customer_id"),
                new ColumnRef("customers", "customer_id"));
        var snapshot = new SchemaRegistryService.CatalogSnapshot(
                "v1",
                ZoneId.of("Asia/Kolkata"),
                new AnalyticsSchema(Map.of("orders", orders, "customers", customers), List.of(rel)),
                Map.of("REVENUE", new SemanticDefinitions.Metric(
                        "REVENUE", "orders", SemanticDefinitions.Calculation.SUM,
                        List.of(new ColumnRef("orders", "total_amount")),
                        List.of(new SemanticDefinitions.Filter(new ColumnRef("orders", "status"), "COMPLETED")),
                        Set.of("CITY"))),
                Map.of("CITY", new SemanticDefinitions.Dimension(
                        "CITY", SemanticDefinitions.DimensionKind.FIELD,
                        new ColumnRef("customers", "city"), null)),
                Map.of("REVENUE", List.of("revenue", "sales")),
                Map.of("CITY", List.of("city")));
        when(registry.snapshot()).thenReturn(snapshot);

        var controller = new SchemaController(registry);

        var schema = controller.schema();
        assertThat(schema.version()).isEqualTo("v1");
        assertThat(schema.businessTimezone()).isEqualTo("Asia/Kolkata");
        assertThat(schema.tables()).extracting(SchemaController.TableResponse::name)
                .containsExactly("customers", "orders");
        assertThat(schema.relationships()).hasSize(1);
        assertThat(schema.relationships().getFirst().fromTable()).isEqualTo("orders");
        assertThat(schema.relationships().getFirst().toTable()).isEqualTo("customers");

        var glossary = controller.glossary();
        assertThat(glossary.metrics()).hasSize(1);
        assertThat(glossary.metrics().getFirst().displayName()).isEqualTo("Revenue");
        assertThat(glossary.metrics().getFirst().synonyms()).containsExactly("revenue", "sales");
        assertThat(glossary.dimensions()).hasSize(1);
        assertThat(glossary.dimensions().getFirst().displayName()).isEqualTo("City");
    }
}
