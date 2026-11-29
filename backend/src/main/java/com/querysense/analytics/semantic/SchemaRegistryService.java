package com.querysense.analytics.semantic;

import com.querysense.analytics.semantic.AnalyticsSchema.ColumnRef;
import com.querysense.analytics.semantic.SemanticDefinitions.Dimension;
import com.querysense.analytics.semantic.SemanticDefinitions.Metric;
import com.querysense.analytics.semantic.SemanticDefinitions.MetricPlan;
import com.querysense.analytics.semantic.SemanticDefinitions.SynonymMatch;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import javax.sql.DataSource;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;

@Service
@Profile("!smoke")
public class SchemaRegistryService {
    private final SemanticConfig config;
    private final AnalyticsMetadataReader metadata;
    private final java.time.Month fiscalYearStartMonth;
    private volatile SemanticCatalog current;

    public SchemaRegistryService(@Qualifier("analyticsDataSource") DataSource dataSource,
                                 @Value("${querysense.semantic.metadata-timeout-seconds}") int timeoutSeconds,
                                 @Value("${querysense.semantic.business-timezone}") String timezoneOverride,
                                 @Value("${querysense.semantic.fiscal-year-start-month}") int fiscalStartMonth) {
        fiscalYearStartMonth = java.time.Month.of(fiscalStartMonth);
        config = SemanticConfig.load().withTimezoneOverride(timezoneOverride);
        metadata = new AnalyticsMetadataReader(dataSource, timeoutSeconds);
        current = readCatalog();
    }

    public AnalyticsSchema schema() {
        return current.schema;
    }

    public Map<String, Metric> metrics() {
        return current.metrics;
    }

    public Map<String, Dimension> dimensions() {
        return current.dimensions;
    }

    public record CatalogSnapshot(String version, java.time.ZoneId businessTimezone, AnalyticsSchema schema,
                                  Map<String, Metric> metrics, Map<String, Dimension> dimensions,
                                  Map<String, List<String>> metricSynonyms,
                                  Map<String, List<String>> dimensionSynonyms) {}

    public CatalogSnapshot snapshot() {
        var snap = current;
        return new CatalogSnapshot(snap.version, snap.timezone, snap.schema, snap.metrics, snap.dimensions,
                snap.metricSynonyms(), snap.dimensionSynonyms());
    }

    public java.time.ZoneId businessTimezone() {
        return current.timezone;
    }

    public java.time.Month fiscalYearStartMonth() {
        return fiscalYearStartMonth;
    }

    public String catalogVersion() {
        return current.version;
    }

    public Map<String, List<String>> metricSynonyms() {
        return current.metricSynonyms();
    }

    public Map<String, List<String>> dimensionSynonyms() {
        return current.dimensionSynonyms();
    }

    public AnalyticsSchema.Column resolveColumn(String grain, ColumnRef column) {
        var snapshot = current;
        var metadataColumn = snapshot.column(column);
        snapshot.path(grain, column.table());
        return metadataColumn;
    }

    public List<SynonymMatch> link(String text) {
        return current.link(text);
    }

    public MetricPlan resolve(String metricId, Set<String> dimensionIds) {
        return current.plan(metricId, dimensionIds);
    }

    /** Internal refresh. An invalid or unavailable replacement leaves the last valid snapshot in place. */
    public synchronized void refresh() {
        current = readCatalog();
    }

    public String promptContext(Map<String, Set<String>> selections) {
        var snapshot = current;
        if (selections.isEmpty()) {
            return "";
        }
        var columns = new TreeSet<ColumnRef>(Comparator.comparing(ColumnRef::table).thenComparing(ColumnRef::column));
        var context = new StringBuilder("Semantic catalog ").append(snapshot.version)
                .append("; timezone=").append(snapshot.timezone).append("; currency=INR\n");
        selections.keySet().stream().sorted().forEach(metricId -> {
            var plan = snapshot.plan(metricId, selections.get(metricId));
            var metric = plan.metric();
            context.append(metric.id()).append(" grain=analytics.").append(metric.grain())
                    .append(" calculation=").append(metric.calculation().rule())
                    .append(" operands=").append(metric.operands()).append('\n');
            columns.addAll(metric.operands());
            var grainKey = snapshot.schema.tables().get(metric.grain()).primaryKey();
            grainKey.forEach(key -> columns.add(new ColumnRef(metric.grain(), key)));
            metric.requiredFilters().forEach(filter -> {
                columns.add(filter.column());
                context.append("  require ").append(filter.column()).append(" = ").append(filter.value()).append('\n');
            });
            plan.dimensions().forEach(dimension -> {
                columns.add(dimension.column());
                context.append("  ").append(dimension.id()).append('=').append(dimension.kind())
                        .append('(').append(dimension.column()).append(')');
                if (dimension.entityKey() != null) {
                    columns.add(dimension.entityKey());
                    context.append(" key=").append(dimension.entityKey());
                }
                context.append('\n');
            });
            plan.joins().forEach(join -> {
                columns.add(join.foreignKey());
                columns.add(join.primaryKey());
                context.append("  many-to-one ").append(join.foreignKey())
                        .append(" -> ").append(join.primaryKey()).append('\n');
            });
        });
        columns.forEach(column -> context.append(column).append(' ').append(snapshot.column(column).type()).append('\n'));
        return context.toString();
    }

    private SemanticCatalog readCatalog() {
        return new SemanticCatalog(config, metadata.read(config));
    }
}
