const { contextBridge, ipcRenderer } = require('electron')

function subscribe(channel, handler) {
  const wrapped = (_event, payload) => handler(payload)
  ipcRenderer.on(channel, wrapped)
  return () => ipcRenderer.removeListener(channel, wrapped)
}

contextBridge.exposeInMainWorld('xunlianDesktop', {
  isDesktop: true,
  platform: process.platform,

  // Custom frameless window controls
  minimize: () => ipcRenderer.send('window:minimize'),
  toggleMaximize: () => ipcRenderer.send('window:toggle-maximize'),
  close: () => ipcRenderer.send('window:close'),
  isMaximized: () => ipcRenderer.invoke('window:is-maximized'),
  onMaximizedChange: (handler) => subscribe('window:maximized-changed', handler),

  // Pet & Spotlight controls
  togglePet: () => ipcRenderer.send('desktop:toggle-pet'),
  getPetVisible: () => ipcRenderer.invoke('desktop:pet-visible'),
  onPetVisibilityChange: (handler) => subscribe('desktop:pet-visibility', handler),
  openSpotlight: () => ipcRenderer.send('desktop:open-spotlight'),
  getSpotlightShortcut: () => ipcRenderer.invoke('desktop:spotlight-shortcut'),
  notifyEvent: (payload) => ipcRenderer.send('desktop:notify-event', payload),

  // Local C++/Python/Java Runner & File Watcher
  getToolchains: () => ipcRenderer.invoke('runner:toolchains'),
  runSamples: (req) => ipcRenderer.invoke('runner:run', req),
  runStressTest: (req) => ipcRenderer.invoke('runner:stress', req),
  pickCodeFile: () => ipcRenderer.invoke('runner:pick-file'),
  readCodeFile: (filePath) => ipcRenderer.invoke('runner:read-file', filePath),
  watchCodeFile: (filePath) => ipcRenderer.invoke('runner:watch-file', filePath),
  unwatchCodeFile: () => ipcRenderer.invoke('runner:unwatch-file'),
  onWatchedFileChanged: (handler) => subscribe('runner:file-changed', handler),

  // Competitive Companion & Clipboard OJ Sensing
  getCompanionStatus: () => ipcRenderer.invoke('companion:status'),
  simulateCompanion: () => ipcRenderer.invoke('companion:simulate'),
  onCompanionProblem: (handler) => subscribe('companion:problem', handler),
  onClipboardProblem: (handler) => subscribe('clipboard:problem', handler),
  onNavigateAction: (handler) => subscribe('desktop:navigate-action', handler),
})
