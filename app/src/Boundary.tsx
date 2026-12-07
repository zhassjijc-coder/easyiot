import { Component, type ReactNode } from 'react'

export default class Boundary extends Component<{ children: ReactNode }, { failed: boolean }> {
  state = { failed: false }
  static getDerivedStateFromError() { return { failed: true } }
  render() {
    return this.state.failed
      ? <div className="login"><h1>页面遇到异常</h1><button onClick={() => location.reload()}>重新加载</button></div>
      : this.props.children
  }
}
