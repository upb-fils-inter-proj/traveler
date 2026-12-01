/** The short reason next to a disabled entry point. */
export default function FeatureNotice({ message }: { message: string | null }) {
  if (message === null) return null
  return (
    <p className="feature-notice" role="status">
      {message}
    </p>
  )
}
