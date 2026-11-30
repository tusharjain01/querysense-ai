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
              stroke="var(--primary)"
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
                  fill="var(--primary)"
                  fillOpacity={1 - (idx % 5) * 0.14}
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
              fill="var(--primary)"
              radius={[4, 4, 0, 0]}
            />
          </BarChart>
        )}
      </ResponsiveContainer>
    </div>
  )
}
