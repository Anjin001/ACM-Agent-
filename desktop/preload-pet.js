const { contextBridge, ipcRenderer } = require('electron')

contextBridge.exposeInMainWorld('maoguaiPet', {
  setIgnoreMouse: (ignore) => ipcRenderer.send('pet:set-ignore-mouse', !!ignore),
  dragStart: () => ipcRenderer.send('pet:drag-start'),
  dragMove: () => ipcRenderer.send('pet:drag-move'),
  dragEnd: () => ipcRenderer.send('pet:drag-end'),
  openMain: (hash) => ipcRenderer.send('pet:open-main', hash || ''),
  openAction: (payload) => ipcRenderer.send('pet:action', payload),
  openSpotlight: () => ipcRenderer.send('desktop:open-spotlight'),
  hidePet: () => ipcRenderer.send('pet:hide'),
  openExternal: (url) => ipcRenderer.send('pet:open-external', url),
  api: (path, method, body) => ipcRenderer.invoke('pet:api', { path, method: method || 'GET', body }),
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
