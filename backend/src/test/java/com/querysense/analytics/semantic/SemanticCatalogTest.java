package com.querysense.analytics.semantic;

import com.querysense.analytics.semantic.AnalyticsSchema.Column;
import com.querysense.analytics.semantic.AnalyticsSchema.ColumnRef;
import com.querysense.analytics.semantic.AnalyticsSchema.DataType;
import com.querysense.analytics.semantic.AnalyticsSchema.Relationship;
import com.querysense.analytics.semantic.AnalyticsSchema.Table;
import com.querysense.analytics.semantic.SemanticDefinitions.Metric;
import java.util.HashMap;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SemanticCatalogTest {
    private final SemanticConfig config = SemanticConfig.load();

    @Test
    void resolvesDirectedPathsAndRejectsFanOut() {
        var catalog = new SemanticCatalog(config, schema(config.relationships()));
        assertThat(catalog.metrics.keySet()).containsExactlyInAnyOrder(
                "REVENUE", "PRODUCT_REVENUE", "ORDER_COUNT", "UNITS_SOLD", "GROSS_PROFIT", "AVG_ORDER_VALUE");
        var plan = catalog.plan("PRODUCT_REVENUE", Set.of("CATEGORY", "MONTH", "CITY"));
        assertThat(plan.joins()).containsExactly(config.relationships().get(1), config.relationships().get(2),
                config.relationships().get(3), config.relationships().getFirst());
        assertThat(plan.metric().requiredFilters().getFirst().value()).isEqualTo("COMPLETED");
        assertThatThrownBy(() -> catalog.plan("REVENUE", Set.of("PRODUCT")))
                .hasMessageContaining("Unsupported dimension");
        assertThatThrownBy(() -> catalog.plan("AVG_ORDER_VALUE", Set.of("CATEGORY")))
                .hasMessageContaining("Unsupported dimension");

        var revenue = catalog.metrics.get("REVENUE");
        assertThatThrownBy(() -> new SemanticCatalog(
                withMetric(new Metric(revenue.id(), revenue.grain(), revenue.calculation(), revenue.operands(),
                        revenue.requiredFilters(), Set.of("PRODUCT"))), schema(config.relationships())))
                .hasMessageContaining("No fan-out-safe join");
    }

    @Test
    void linksLongestPhrasesInOrderAndPreservesAmbiguousCandidates() {
        var catalog = new SemanticCatalog(config, schema(config.relationships()));
        var matches = catalog.link("PRODUCT-revenue, sales for buyer by delivery city; sales.");
        assertThat(matches).extracting(SemanticDefinitions.SynonymMatch::phrase)
                .containsExactly("product revenue", "sales", "buyer");
        assertThat(matches.get(0).metrics()).containsExactly("PRODUCT_REVENUE");
        assertThat(matches.get(1).metrics()).containsExactlyInAnyOrder("REVENUE", "UNITS_SOLD");
        assertThat(matches.get(2).dimensions()).containsExactly("CUSTOMER");
        assertThat(catalog.link("wholesales app.users")).isEmpty();
        assertThat(catalog.link("net revenue, net sales and refund-adjusted revenue")).isEmpty();
    }

    @Test
    void rejectsPrivateColumnAndMissingMandatoryFilter() {
        var revenue = config.metrics().getFirst();
        var privateColumn = new Metric(revenue.id(), revenue.grain(), revenue.calculation(),
                List.of(new ColumnRef("orders", "private_column")), revenue.requiredFilters(), revenue.dimensions());
        assertThatThrownBy(() -> new SemanticCatalog(withMetric(privateColumn), schema(config.relationships())))
                .hasMessageContaining("Unsupported analytics column");
        var noFilter = new Metric(revenue.id(), revenue.grain(), revenue.calculation(),
                revenue.operands(), List.of(), revenue.dimensions());
        assertThatThrownBy(() -> new SemanticCatalog(withMetric(noFilter), schema(config.relationships())))
                .hasMessageContaining("must filter completed orders");
    }

    @Test
    void rejectsRelationshipsTargetingNonKeys() {
        var bad = new Relationship(new ColumnRef("orders", "order_id"),
                new ColumnRef("order_items", "order_id"));
        assertThatThrownBy(() -> new SemanticCatalog(config, schema(List.of(bad))))
                .hasMessageContaining("Invalid relationship");
    }

    @Test
    void rejectsAmbiguousAndCyclicPaths() {
        var ambiguous = new java.util.ArrayList<>(config.relationships());
        ambiguous.add(new Relationship(new ColumnRef("order_items", "item_id"),
                new ColumnRef("customers", "customer_id")));
        assertThatThrownBy(() -> new SemanticCatalog(config, schema(ambiguous)))
                .hasMessageContaining("Cyclic or ambiguous join path");

        var cyclic = new java.util.ArrayList<>(config.relationships());
        cyclic.add(new Relationship(new ColumnRef("customers", "customer_id"),
                new ColumnRef("orders", "order_id")));
        assertThatThrownBy(() -> new SemanticCatalog(config, schema(cyclic)))
                .hasMessageContaining("Cyclic or ambiguous join path");
    }

    private SemanticConfig withMetric(Metric metric) {
        return new SemanticConfig(config.version(), config.businessTimezone(), config.views(), config.relationships(),
                List.of(metric), config.dimensions(), config.synonyms());
    }

    private AnalyticsSchema schema(List<Relationship> relationships) {
        var tables = new HashMap<String, Table>();
        config.views().forEach((name, view) -> {
            var columns = new HashMap<String, Column>();
            view.columns().forEach(column -> columns.put(column, new Column(column, switch (column) {
                case "order_date" -> DataType.TIMESTAMPTZ;
                case "name", "city", "state", "status" -> DataType.TEXT;
                default -> DataType.BIGINT;
            }, null, null, false)));
            tables.put(name, new Table(name, columns, List.of(view.primaryKey())));
        });
        return new AnalyticsSchema(tables, relationships);
    }
}
