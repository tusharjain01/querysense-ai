package com.querysense.analytics.execution;

public record ChartSuggestion(ChartType type, String xColumn, String yColumn) {
    public enum ChartType {
        BAR, LINE, PIE
    }
}
