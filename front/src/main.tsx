import ReactDOM from 'react-dom/client'
import { ConfigProvider, theme as antdTheme } from 'antd'
import zhCN from 'antd/locale/zh_CN'
import dayjs from 'dayjs'
import 'dayjs/locale/zh-cn'
import App from './App'
import { lightTheme } from './theme'
import './styles/global.css'

dayjs.locale('zh-cn')

// 静态消息和确认框使用与页面相同的主题、语言配置。
ConfigProvider.config({
  holderRender: (children) => <ConfigProvider locale={zhCN} theme={{ ...lightTheme, algorithm: antdTheme.defaultAlgorithm }}>{children}</ConfigProvider>,
})

ReactDOM.createRoot(document.getElementById('root') as HTMLElement).render(
  <ConfigProvider locale={zhCN} theme={{ ...lightTheme, algorithm: antdTheme.defaultAlgorithm }}>
    <App />
  </ConfigProvider>,
)
