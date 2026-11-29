/** Number and date formatting follows the language of the interface. */
export function numberFormat(language: string | undefined) {
  const format = new Intl.NumberFormat(language)
  return (value: number) => format.format(value)
}

/** A calendar day (YYYY-MM-DD) as a short date. It is read as UTC so that the day never shifts. */
export function dayFormat(language: string | undefined) {
  const format = new Intl.DateTimeFormat(language, { dateStyle: 'medium', timeZone: 'UTC' })
  return (day: string) => format.format(new Date(`${day}T00:00:00Z`))
}
