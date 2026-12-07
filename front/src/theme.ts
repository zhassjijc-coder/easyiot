import type { ThemeConfig } from 'antd'

/** 白蓝色工作台主题。 */
export const lightTheme: ThemeConfig = {
  token: {
    colorPrimary: '#2463eb',
    colorInfo: '#2463eb',
    colorSuccess: '#16a38b',
    colorWarning: '#e99a20',
    colorError: '#ed5c70',
    colorBgBase: '#ffffff',
    colorBgLayout: '#f5f7fb',
    colorBgContainer: '#ffffff',
    colorBgElevated: '#ffffff',
    colorText: '#18243b',
    colorTextSecondary: '#7b879c',
    colorBorder: '#dfe6f0',
    colorBorderSecondary: '#edf1f7',
    borderRadius: 9,
    borderRadiusLG: 14,
    controlHeight: 36,
    fontFamily: "'Inter', -apple-system, BlinkMacSystemFont, 'Segoe UI', 'PingFang SC', 'Microsoft YaHei', sans-serif",
  },
  components: {
    Layout: { siderBg: '#ffffff', headerBg: '#ffffff', bodyBg: '#f5f7fb', headerHeight: 76 },
    Menu: {
      itemBg: 'transparent',
      itemColor: '#718096',
      itemSelectedBg: '#edf3ff',
      itemSelectedColor: '#2463eb',
      itemHoverBg: '#f7f9fd',
      itemBorderRadius: 9,
      itemHeight: 44,
      iconSize: 18,
      itemMarginBlock: 5,
    },
    Card: { colorBorderSecondary: '#e9eef5', headerFontSize: 15, paddingLG: 24 },
    Table: { headerBg: '#f8faff', headerColor: '#728099', rowHoverBg: '#f6f9ff', cellPaddingBlock: 16 },
    Button: { primaryShadow: '0 4px 10px rgba(36, 99, 235, 0.15)', fontWeight: 500 },
    Input: { activeShadow: '0 0 0 3px rgba(36, 99, 235, 0.08)' },
    Select: { optionSelectedBg: '#edf3ff' },
    Tabs: { inkBarColor: '#2463eb' },
  },
}
