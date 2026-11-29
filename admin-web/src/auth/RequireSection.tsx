import { Navigate, Outlet } from 'react-router'
import { defaultSectionPath, SECTIONS } from '../sections.ts'
import { useStaff } from './staff.ts'

/** Sends the user to their own default section when their role may not use this one. */
export default function RequireSection({ path }: { path: string }) {
  const { role } = useStaff()
  const section = SECTIONS.find((item) => item.path === path)
  if (!section || !(section.roles as readonly string[]).includes(role)) {
    return <Navigate to={defaultSectionPath(role)} replace />
  }
  return <Outlet />
}
