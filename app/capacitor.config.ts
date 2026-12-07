import type { CapacitorConfig } from '@capacitor/cli'
const config: CapacitorConfig = {
  appId: 'com.easyiot.mobile', appName: 'EasyIoT', webDir: 'dist',
  server: { androidScheme: 'https' },
  android: { backgroundColor: '#f4f7fc' },
}
export default config
