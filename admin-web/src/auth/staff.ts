import { createContext, useContext } from 'react'
import type { StaffRole } from '../sections.ts'

/** The signed-in staff member, as the admin backend reports it. */
export interface Staff {
  email: string
  role: StaffRole
}

export const StaffContext = createContext<Staff | null>(null)

/** The signed-in staff member. Only works below RequireStaff. */
export function useStaff(): Staff {
  const staff = useContext(StaffContext)
  if (staff === null) throw new Error('useStaff needs RequireStaff above it')
  return staff
}
