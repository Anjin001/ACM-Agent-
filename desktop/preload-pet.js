const { contextBridge, ipcRenderer } = require('electron')

contextBridge.exposeInMainWorld('maoguaiPet', {
  setIgnoreMouse: (ignore) => ipcRenderer.send('pet:set-ignore-mouse', !!ignore),
  dragStart: () => ipcRenderer.send('pet:drag-start'),
  dragMove: () => ipcRenderer.send('pet:drag-move'),
  dragEnd: () => ipcRenderer.send('pet:drag-end'),
  fitPanel: () => ipcRenderer.send('pet:fit-panel'),
  openMain: (hash) => ipcRenderer.send('pet:open-main', hash || ''),
  openAction: (payload) => ipcRenderer.send('pet:action', payload),
  openSpotlight: () => ipcRenderer.send('desktop:open-spotlight'),
  hidePet: () => ipcRenderer.send('pet:hide'),
  openExternal: (url) => ipcRenderer.send('pet:open-external', url),
  api: (path, method, body) => ipcRenderer.invoke('pet:api', { path, method: method || 'GET', body }),

  // IDE & Pet Submit Bridge
  getIdeContext: () => ipcRenderer.invoke('pet:ide-context'),
  openProblemInIde: (payload) => ipcRenderer.invoke('pet:open-in-ide', payload),
  runPetSubmit: (payload) => ipcRenderer.invoke('pet:submit-check', payload),
  launchOjSubmit: (payload) => ipcRenderer.invoke('pet:launch-oj', payload),
  showOjWindow: () => ipcRenderer.invoke('pet:show-oj-window'),
  recordLocalComplete: (payload) => ipcRenderer.invoke('pet:record-complete', payload),
  openOjLogin: (platform) => ipcRenderer.invoke('pet:oj-login', platform),
  openWorkspaceFolder: () => ipcRenderer.send('pet:open-workspace-dir'),

  onIdeContext: (handler) => {
    const wrapped = (_event, payload) => handler(payload)
    ipcRenderer.on('pet:ide-context', wrapped)
    return () => ipcRenderer.removeListener('pet:ide-context', wrapped)
  },
  onOjStatus: (handler) => {
    const wrapped = (_event, payload) => handler(payload)
    ipcRenderer.on('pet:oj-status', wrapped)
    return () => ipcRenderer.removeListener('pet:oj-status', wrapped)
  },
  onOjVerdict: (handler) => {
    const wrapped = (_event, payload) => handler(payload)
    ipcRenderer.on('pet:oj-verdict', wrapped)
    return () => ipcRenderer.removeListener('pet:oj-verdict', wrapped)
  },
  onCoachEvent: (handler) => {
    const wrapped = (_event, payload) => handler(payload)
    ipcRenderer.on('pet:coach-event', wrapped)
    return () => ipcRenderer.removeListener('pet:coach-event', wrapped)
  },
  onEdgeState: (handler) => {
    const wrapped = (_event, edge) => handler(edge)
    ipcRenderer.on('pet:edge-state', wrapped)
    return () => ipcRenderer.removeListener('pet:edge-state', wrapped)
  },
})
