import { Component, type ReactNode } from 'react'

interface ChartBoundaryProps {
  fallback: ReactNode
  children: ReactNode
}

/** Keeps a chart that fails to load from taking the page with it. */
export default class ChartBoundary extends Component<ChartBoundaryProps, { failed: boolean }> {
  state = { failed: false }

  static getDerivedStateFromError() {
    return { failed: true }
  }

  render() {
    return this.state.failed ? this.props.fallback : this.props.children
  }
}
