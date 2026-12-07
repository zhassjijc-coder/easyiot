import type { PageData } from '@/types'

/** 下拉选择器需要完整选项，按页读取以遵守后端单页大小限制。 */
export async function collectPages<T>(fetchPage: (page: number, size: number) => Promise<PageData<T>>, size = 200): Promise<PageData<T>> {
  const first = await fetchPage(1, size)
  const records = [...(first.records || [])]
  for (let page = 2; records.length < first.total; page++) {
    const next = await fetchPage(page, size)
    if (!next.records?.length) break
    records.push(...next.records)
  }
  return { ...first, records, page: 1, size: records.length }
}
