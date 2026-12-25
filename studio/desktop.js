if (!mobile && window.ipc) {
  const sendCommand = (type, values = {}) => window.ipc.postMessage(JSON.stringify({type, ...values}))
  let state
  let outputRequested
  $('inputTester').hidden = false
  const windowButtons = Array.from(document.querySelectorAll('#windowControls button'))
  const maximize = windowButtons.find(button => button.dataset.window === 'toggleMaximized')
  for (const button of windowButtons) {
    button.disabled = false
    button.onclick = () => window.ipc.postMessage(JSON.stringify({window: button.dataset.window}))
  }
  $('share').hidden = false
  $('delivery').hidden = false
  $('pairDesktop').hidden = false
  $('disconnect').onclick = () => sendCommand('disconnect')
  $('credentials').hidden = true
  $('share').onclick = () => sendCommand('share', {layout: JSON.parse(JSON.stringify(layout(), (key, value) => key === 'value' ? undefined : value))})
  $('outputMode').onclick = () => {
    if (!state) return
    outputRequested = !(outputRequested ?? state.enabled)
    sendCommand('output', {enabled: outputRequested})
  }

  const axisNames = ['LX', 'LY', 'RX', 'RY', 'LT', 'RT']
  for (const name of axisNames) {
    const row = document.createElement('label')
    const meter = document.createElement('meter')
    meter.min = name.endsWith('T') ? 0 : -1
    meter.max = 1
    row.append(name, meter)
    $('receivedAxes').append(row)
  }
  function showPairing() {
    $('help').textContent = 'Scan the code in PadForge on Android or enter the address and key manually.'
    $('desktopAddress').value = state?.address || ''
    $('desktopKey').value = state?.secret || ''
    $('pair').showModal()
    updateQr()
  }
  function updateQr() {
    $('qrImage').replaceChildren()
    const address = $('desktopAddress').value.trim()
    if (!window.qrcode || !state?.secret || !validAddress(address)) return
    const qr = window.qrcode(0, 'M')
    qr.addData('padforge:' + address + ':' + state.secret)
    qr.make()
    const image = document.createElement('img')
    image.src = qr.createDataURL(5, 20)
    image.alt = 'PadForge pairing code'
    $('qrImage').append(image)
  }
  function validAddress(ip) {
    return /^\d{1,3}(\.\d{1,3}){3}$/.test(ip) && ip.split('.').every(part => Number(part) <= 255)
  }
  $('desktopAddress').oninput = updateQr
  $('pairHost').onclick = showPairing
  $('pair').addEventListener('close', () => {
    $('desktopKey').value = ''
    $('qrImage').replaceChildren()
  })
  const qrScript = document.createElement('script')
  qrScript.src = 'qrcode.js'
  qrScript.onload = () => { if ($('pair').open) updateQr() }
  document.head.append(qrScript)
  window.desktopStatus = data => {
    const keyChanged = state?.secret !== data.secret
    state = data
    if (data.peer) rememberDevice(data.peer)
    if (outputRequested === state.enabled) outputRequested = undefined
    $('hostState').textContent = data.error ? 'Offline' : data.peer ? 'Connected' : data.secret ? 'Ready' : 'Starting'
    const receiverLabel = data.peer ? 'Phone connected' : data.error ? 'Receiver offline' : data.secret ? 'Receiver ready' : 'Starting receiver'
    $('receiverLabel').textContent = receiverLabel
    $('receiverBadge').title = receiverLabel + ' · Open Connection'
    $('receiverBadge').setAttribute('aria-label', $('receiverBadge').title)
    $('receiverBadge').classList.toggle('connected', !!data.peer)
    const windowAction = data.maximized ? 'Restore window' : 'Maximize'
    if (maximize.title !== windowAction) {
      maximize.title = windowAction
      maximize.setAttribute('aria-label', windowAction)
      maximize.querySelector('path').setAttribute('d', icons[data.maximized ? 'WindowRestore' : 'WindowMax'])
    }
    $('hostName').textContent = data.peer || 'Windows receiver'
    $('hostText').textContent = data.error || (data.address ? data.address + ' · UDP 47982' : 'Choose the PC address when pairing')
    $('pairHost').disabled = !data.secret || !!data.error
    $('share').disabled = !data.peer
    $('disconnect').hidden = !data.peer
    $('delivery').textContent = data.delivery
    $('outputMode').textContent = data.enabled ? 'Pause output' : 'Enable output'
    $('xboxStatus').textContent = data.xbox ? 'Xbox 360 available' : data.xboxError || 'Checking Xbox 360…'
    const input = Engine.decode(data.input)
    Array.from($('receivedAxes').querySelectorAll('meter')).forEach((meter, index) => {
      const value = input[axisNames[index]] || 0
      meter.value = value
      meter.title = Math.round(value * 100) + '%'
    })
    $('receivedKeys').textContent = Object.entries(input)
      .filter(([name, value]) => !axisNames.includes(name) && value)
      .map(([name, value]) => name.startsWith('Mouse ') ? name + ' ' + value : name).join(' · ') || 'Neutral'
    if (keyChanged && $('pair').open) {
      $('desktopAddress').value = data.address
      $('desktopKey').value = data.secret
      updateQr()
    }
  }
  sendCommand('ready')
}
