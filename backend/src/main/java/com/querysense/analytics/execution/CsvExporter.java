package com.querysense.analytics.execution;

import com.querysense.analytics.execution.QueryResult.ColumnMeta;
import com.querysense.analytics.execution.QueryResult.ColumnType;
import java.util.List;

/**
 * RFC-4180 CSV serializer with spreadsheet formula-injection neutralization
 * for untrusted text cells and headers.
 */
public final class CsvExporter {
    private CsvExporter() {}

    public static String toCsv(QueryResult result) {
        var sb = new StringBuilder();
        var columns = result.columns();
        for (int i = 0; i < columns.size(); i++) {
            if (i > 0) sb.append(',');
            sb.append(quote(neutralizeFormula(columns.get(i).name())));
        }
        sb.append("\r\n");

        for (List<Object> row : result.rows()) {
            for (int i = 0; i < columns.size(); i++) {
                if (i > 0) sb.append(',');
                Object value = i < row.size() ? row.get(i) : null;
                sb.append(formatCell(value, columns.get(i)));
            }
            sb.append("\r\n");
        }
        return sb.toString();
    }

    private static String formatCell(Object value, ColumnMeta meta) {
        if (value == null) {
            return "";
        }
        if (meta.type() == ColumnType.DECIMAL || meta.type() == ColumnType.INTEGER
                || meta.type() == ColumnType.BOOLEAN) {
            return quote(value.toString());
        }
        return quote(neutralizeFormula(value.toString()));
    }

    /**
     * Prefix untrusted text starting with formula triggers (=, +, -, @, tab, CR)
     * with a leading single quote to neutralize spreadsheet formula execution.
     */
    static String neutralizeFormula(String text) {
        if (text == null || text.isEmpty()) {
            return "";
        }
        char first = text.charAt(0);
        String trimmed = text.stripLeading();
        char trimmedFirst = trimmed.isEmpty() ? '\0' : trimmed.charAt(0);
        if (isFormulaTrigger(first) || isFormulaTrigger(trimmedFirst)) {
            return "'" + text;
        }
        return text;
    }

    private static boolean isFormulaTrigger(char ch) {
        return ch == '=' || ch == '+' || ch == '-' || ch == '@'
                || ch == '\t' || ch == '\r' || ch == '\n';
    }

    private static String quote(String cell) {
        boolean needsQuotes = cell.indexOf(',') >= 0 || cell.indexOf('"') >= 0
                || cell.indexOf('\n') >= 0 || cell.indexOf('\r') >= 0;
        if (!needsQuotes) {
            return cell;
        }
        return "\"" + cell.replace("\"", "\"\"") + "\"";
    }
}
