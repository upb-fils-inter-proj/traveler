import { useTranslation } from 'react-i18next'
import {
  CartesianGrid,
  Legend,
  Line,
  LineChart,
  ResponsiveContainer,
  Tooltip,
  XAxis,
  YAxis,
} from 'recharts'
import type { DayStats } from '../api/statistics.ts'
import { dayFormat, numberFormat } from './format.ts'

interface DaysChartProps {
  days: DayStats[]
  from: string
  to: string
}

/** Claims, route inclusions and redemptions per day. Loaded on demand, because the chart library is big. */
export default function DaysChart({ days, from, to }: DaysChartProps) {
  const { t, i18n } = useTranslation()
  const formatDay = dayFormat(i18n.resolvedLanguage)
  const formatNumber = numberFormat(i18n.resolvedLanguage)
  const alt = t('stats.chart.alt', { from: formatDay(from), to: formatDay(to) })

  return (
    <div className="stats-chart" role="img" aria-label={alt}>
      <ResponsiveContainer width="100%" height="100%">
        <LineChart data={days} accessibilityLayer={false}>
          <CartesianGrid strokeDasharray="3 3" />
          <XAxis dataKey="day" tickFormatter={formatDay} minTickGap={24} />
          <YAxis allowDecimals={false} tickFormatter={formatNumber} width={48} />
          <Tooltip
            labelFormatter={(day) => formatDay(String(day))}
            formatter={(value) => formatNumber(Number(value))}
          />
          <Legend />
          <Line
            type="monotone"
            dataKey="claims"
            name={t('stats.totals.claims')}
            stroke="#1d4ed8"
            strokeWidth={2}
            dot={false}
          />
          <Line
            type="monotone"
            dataKey="routeInclusions"
            name={t('stats.totals.routeInclusions')}
            stroke="#b45309"
            strokeWidth={2}
            strokeDasharray="6 3"
            dot={false}
          />
          <Line
            type="monotone"
            dataKey="redemptions"
            name={t('stats.totals.redemptions')}
            stroke="#047857"
            strokeWidth={2}
            strokeDasharray="2 2"
            dot={false}
          />
        </LineChart>
      </ResponsiveContainer>
    </div>
  )
}
