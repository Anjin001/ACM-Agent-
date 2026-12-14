const { contextBridge, ipcRenderer } = require('electron')

contextBridge.exposeInMainWorld('xunlianSpotlight', {
  hide: () => ipcRenderer.send('spotlight:hide'),
  api: (apiPath, method, body) =>
    ipcRenderer.invoke('pet:api', { path: apiPath, method: method || 'GET', body }),
  openAction: (payload) => ipcRenderer.send('spotlight:action', payload),
  togglePet: () => ipcRenderer.send('desktop:toggle-pet'),
  openExternal: (url) => ipcRenderer.send('pet:open-external', url),
  getContext: () => ipcRenderer.invoke('spotlight:context'),
  onShown: (handler) => {
    const wrapped = (_event, ctx) => handler(ctx)
    ipcRenderer.on('spotlight:shown', wrapped)
    return () => ipcRenderer.removeListener('spotlight:shown', wrapped)
  },
})
