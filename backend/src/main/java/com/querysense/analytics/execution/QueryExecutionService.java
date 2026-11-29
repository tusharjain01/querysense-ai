package com.querysense.analytics.execution;

import com.querysense.analytics.execution.QueryResult.ColumnMeta;
import com.querysense.analytics.execution.QueryResult.ColumnType;
import com.querysense.analytics.generation.QueryParameter;
import com.querysense.analytics.validation.ValidatedQuery;
import com.querysense.common.web.ApiException;
import com.querysense.common.web.ErrorCode;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.math.BigDecimal;
import java.sql.Date;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.jdbc.core.ResultSetExtractor;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.support.JdbcTransactionManager;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Executes only {@link ValidatedQuery} instances against the restricted read-only
 * analytics data source with named parameter binding, statement timeouts, and
 * bounded result mapping.
 */
@Service
@Profile("!smoke")
public class QueryExecutionService {
    private static final long MAX_SAFE_JS_INTEGER = 9_007_199_254_740_991L;

    private final NamedParameterJdbcTemplate analyticsJdbc;
    private final TransactionTemplate readOnlyTransactions;
    private final int maxRows;
    private final MeterRegistry meters;

    public QueryExecutionService(
            NamedParameterJdbcTemplate analyticsJdbc,
            JdbcTransactionManager analyticsTransactions,
            int maxRows) {
        this(analyticsJdbc, analyticsTransactions, maxRows, new SimpleMeterRegistry());
    }

    @Autowired
    public QueryExecutionService(
            @Qualifier("analyticsJdbcTemplate") NamedParameterJdbcTemplate analyticsJdbc,
            @Qualifier("analyticsTransactionManager") JdbcTransactionManager analyticsTransactions,
            @Value("${querysense.analytics.max-rows:101}") int maxRows,
            MeterRegistry meters) {
        this.analyticsJdbc = analyticsJdbc;
        this.readOnlyTransactions = new TransactionTemplate(analyticsTransactions);
        this.readOnlyTransactions.setReadOnly(true);
        this.maxRows = Math.max(2, maxRows);
        this.meters = meters;
    }

    public QueryResult execute(ValidatedQuery query) {
        Objects.requireNonNull(query, "ValidatedQuery is required");
        MapSqlParameterSource params = bindParameters(query.parameters());
        long startNanos = System.nanoTime();
        Timer.Sample sample = Timer.start(meters);
        String outcome = "error";
        try {
            QueryResult result = readOnlyTransactions.execute(status ->
                    analyticsJdbc.query(query.sql(), params,
                            (ResultSetExtractor<QueryResult>) rs -> mapResultSet(rs, startNanos)));
            outcome = "success";
            return result;
        } catch (QueryTimeoutException exception) {
            outcome = "timeout";
            throw new ApiException(ErrorCode.QUERY_TIMEOUT, exception);
        } catch (DataAccessException exception) {
            throw new ApiException(ErrorCode.DATABASE_EXECUTION_FAILED, exception);
        } finally {
            sample.stop(meters.timer("querysense.db.query.duration", "outcome", outcome));
        }
    }

    private QueryResult mapResultSet(ResultSet rs, long startNanos) throws SQLException {
        ResultSetMetaData meta = rs.getMetaData();
        int colCount = meta.getColumnCount();
        List<ColumnMeta> columns = new ArrayList<>(colCount);
        for (int i = 1; i <= colCount; i++) {
            columns.add(new ColumnMeta(meta.getColumnLabel(i), mapColumnType(meta.getColumnType(i))));
        }

        int displayCap = maxRows - 1;
        List<List<Object>> rows = new ArrayList<>();
        boolean truncated = false;
        while (rs.next()) {
            if (rows.size() >= displayCap) {
                truncated = true;
                break;
            }
            List<Object> row = new ArrayList<>(colCount);
            for (int i = 1; i <= colCount; i++) {
                row.add(convertValue(rs.getObject(i), columns.get(i - 1).type()));
            }
            rows.add(row);
        }
        long elapsedMs = (System.nanoTime() - startNanos) / 1_000_000L;
        return new QueryResult(columns, rows, rows.size(), truncated, elapsedMs);
    }

    private static MapSqlParameterSource bindParameters(List<QueryParameter> parameters) {
        MapSqlParameterSource source = new MapSqlParameterSource();
        for (QueryParameter param : parameters) {
            switch (param.type()) {
                case TEXT -> source.addValue(param.name(), param.value(), Types.VARCHAR);
                case NUMBER -> source.addValue(param.name(), param.value(), Types.NUMERIC);
                case INTEGER -> source.addValue(param.name(), param.value(), Types.INTEGER);
                case TIMESTAMP -> source.addValue(
                        param.name(),
                        OffsetDateTime.ofInstant((Instant) param.value(), ZoneOffset.UTC),
                        Types.TIMESTAMP_WITH_TIMEZONE);
                case TEXT_LIST, NUMBER_LIST -> source.addValue(param.name(), param.value());
            }
        }
        return source;
    }

    private static ColumnType mapColumnType(int sqlType) {
        return switch (sqlType) {
            case Types.NUMERIC, Types.DECIMAL, Types.FLOAT, Types.DOUBLE, Types.REAL -> ColumnType.DECIMAL;
            case Types.BIGINT, Types.INTEGER, Types.SMALLINT, Types.TINYINT -> ColumnType.INTEGER;
            case Types.BOOLEAN, Types.BIT -> ColumnType.BOOLEAN;
            case Types.DATE -> ColumnType.DATE;
            case Types.TIMESTAMP, Types.TIMESTAMP_WITH_TIMEZONE -> ColumnType.TIMESTAMP;
            default -> ColumnType.STRING;
        };
    }

    private static Object convertValue(Object raw, ColumnType type) {
        if (raw == null) {
            return null;
        }
        if (raw instanceof BigDecimal decimal) {
            return decimal.toPlainString();
        }
        if (raw instanceof Number number && type == ColumnType.INTEGER) {
            long val = number.longValue();
            return Math.abs(val) > MAX_SAFE_JS_INTEGER ? Long.toString(val) : val;
        }
        if (raw instanceof Boolean bool) {
            return bool;
        }
        if (raw instanceof Timestamp ts) {
            return ts.toInstant().toString();
        }
        if (raw instanceof OffsetDateTime odt) {
            return odt.toInstant().toString();
        }
        if (raw instanceof Instant instant) {
            return instant.toString();
        }
        if (raw instanceof Date date) {
            return date.toLocalDate().toString();
        }
        if (raw instanceof LocalDate localDate) {
            return localDate.toString();
        }
        return raw.toString();
    }
}
