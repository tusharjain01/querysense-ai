import {
  Bar,
  BarChart,
  CartesianGrid,
  Cell,
  Line,
  LineChart,
  Pie,
  PieChart,
  ResponsiveContainer,
  Tooltip,
  XAxis,
  YAxis,
} from 'recharts'
import type { ChartSuggestion } from './workspaceTypes'

const CHART_COLORS = [
  '#4f46e5',
  '#6366f1',
  '#818cf8',
  '#0ea5e9',
  '#14b8a6',
  '#f59e0b',
]

export default function QueryChart({
  chartData,
  suggestedChart,
}: {
  chartData: { x: string; y: number }[]
  suggestedChart: ChartSuggestion
}) {
  return (
    <div className="h-72 w-full" aria-label="Query chart visualization">
      <ResponsiveContainer width="100%" height="100%">
        {suggestedChart.type === 'LINE' ? (
          <LineChart data={chartData}>
            <CartesianGrid strokeDasharray="3 3" opacity={0.25} />
            <XAxis dataKey="x" tick={{ fontSize: 11 }} />
            <YAxis tick={{ fontSize: 11 }} />
            <Tooltip />
            <Line
              type="monotone"
              dataKey="y"
              name={suggestedChart.yColumn}
              stroke="#4f46e5"
              strokeWidth={2}
            />
          </LineChart>
        ) : suggestedChart.type === 'PIE' ? (
          <PieChart>
            <Tooltip />
            <Pie
              data={chartData}
              dataKey="y"
              nameKey="x"
              cx="50%"
              cy="50%"
              outerRadius={95}
              label
            >
              {chartData.map((_entry, idx) => (
                <Cell
                  key={idx}
                  fill={CHART_COLORS[idx % CHART_COLORS.length]}
                />
              ))}
            </Pie>
          </PieChart>
        ) : (
          <BarChart data={chartData}>
            <CartesianGrid strokeDasharray="3 3" opacity={0.25} />
            <XAxis dataKey="x" tick={{ fontSize: 11 }} />
            <YAxis tick={{ fontSize: 11 }} />
            <Tooltip />
            <Bar
              dataKey="y"
              name={suggestedChart.yColumn}
              fill="#4f46e5"
              radius={[4, 4, 0, 0]}
            />
          </BarChart>
        )}
      </ResponsiveContainer>
    </div>
  )
}
