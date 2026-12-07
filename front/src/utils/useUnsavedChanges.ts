import { useEffect } from 'react'
import { Modal } from 'antd'
import { useBlocker } from 'react-router-dom'

export function useUnsavedChanges(dirty: boolean, saving: boolean) {
  const blocker = useBlocker(dirty || saving)

  useEffect(() => {
    if (blocker.state !== 'blocked') return
    const modal = Modal.confirm({
      title: saving ? '正在保存' : '有未保存的修改',
      content: saving ? '请等待保存完成后再离开。' : '离开后会丢弃本次修改。',
      okText: saving ? '知道了' : '放弃修改',
      cancelText: '继续编辑',
      cancelButtonProps: saving ? { style: { display: 'none' } } : undefined,
      onOk: saving ? blocker.reset : blocker.proceed,
      onCancel: blocker.reset,
    })
    return () => modal.destroy()
  }, [blocker, saving])

  useEffect(() => {
    if (!dirty && !saving) return
    const beforeUnload = (event: BeforeUnloadEvent) => {
      event.preventDefault()
      event.returnValue = ''
    }
    window.addEventListener('beforeunload', beforeUnload)
    return () => window.removeEventListener('beforeunload', beforeUnload)
  }, [dirty, saving])
}
