// Verify SQL authentication, not merely an open adapter TCP port. Never include
// credentials or adapter response bodies in errors shown by the local runner.
export async function checkLocalTdengine(config) {
  let response
  try {
    response = await fetch(`${config.tdengineUrl}/rest/sql`, {
      method: 'POST',
      headers: {
        Authorization: `Basic ${Buffer.from(`${config.tdengineUsername}:${config.tdenginePassword}`, 'utf8').toString('base64')}`,
        'Content-Type': 'text/plain; charset=utf-8',
      },
      body: 'SELECT SERVER_VERSION()',
      signal: AbortSignal.timeout(5000),
    })
  } catch { throw new Error('TDengine adapter is unavailable; check EASYIOT_LOCAL_TDENGINE_URL and start taosd/taosAdapter') }
  if (!response.ok) throw new Error(`TDengine check failed (HTTP ${response.status}); check local TDengine credentials and adapter access`)
  let result
  try { result = await response.json() } catch { throw new Error('TDengine adapter returned an invalid SQL response') }
  if (result.code !== 0 || !Array.isArray(result.data) || !result.data.length) throw new Error('TDengine SQL check failed; check local TDengine credentials and server health')
}
