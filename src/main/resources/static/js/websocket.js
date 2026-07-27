let stompClient = null;

function toggleStompConnection() {
  if (stompClient && stompClient.connected) {
    disconnectStomp();
  } else {
    connectStomp();
  }
}

function connectStomp() {
  const host = document.getElementById('wsHostInput').value.trim();
  const endpoint = `${host}/ws-pipeline`;

  updateConnectionStatus('connecting', 'Connecting...');

  const socket = new SockJS(endpoint);
  stompClient = Stomp.over(socket);
  stompClient.debug = null; // Suppress verbose console logs

  stompClient.connect({}, (frame) => {
    updateConnectionStatus('connected', 'Connected');
    const btn = document.getElementById('connectBtn');
    if (btn) btn.innerHTML = '<i class="fa-solid fa-plug-circle-xmark"></i> Disconnect';
    appendLog('SYSTEM', `WebSocket connected to ${endpoint}`, 0, false);
    reSubscribeTopics();
  }, (error) => {
    updateConnectionStatus('disconnected', 'Disconnected');
    const btn = document.getElementById('connectBtn');
    if (btn) btn.innerHTML = '<i class="fa-solid fa-plug"></i> Connect WebSocket';
    appendLog('SYSTEM', `WebSocket connection failed: ${error}. Retrying in 5s...`, 0, true);
    
    // Auto-reconnect after 5 seconds if connection fails or drops
    setTimeout(connectStomp, 5000);
  });
}

function disconnectStomp() {
  if (stompClient) {
    stompClient.disconnect(() => {
      updateConnectionStatus('disconnected', 'Disconnected');
      const btn = document.getElementById('connectBtn');
      if (btn) btn.innerHTML = '<i class="fa-solid fa-plug"></i> Connect WebSocket';
      appendLog('SYSTEM', 'WebSocket disconnected.', 0, false);
    });
  }
}

function reSubscribeTopics() {
  const pid = currentPipelineId;
  
  if (stompClient && stompClient.subscriptions) {
      // Unsubscribe from old topics if any
      for (const subId in stompClient.subscriptions) {
          stompClient.unsubscribe(subId);
      }
  }

  // 1. Status Topic
  stompClient.subscribe(`/topic/pipeline/${pid}/status`, (msg) => {
    const dto = JSON.parse(msg.body);
    applyStepStatusUpdate(dto);
    appendLog('STATUS_TOPIC', `Node ${dto.step} -> ${dto.state} (${dto.statusMessage})`, 0, dto.state === 'FAILED');
  });

  // 2. Log Topic
  stompClient.subscribe(`/topic/pipeline/${pid}/logs`, (msg) => {
    const dto = JSON.parse(msg.body);
    appendLog(dto.className, dto.currentLineContent, dto.lineNumber, dto.isError);
  });

  // 3. Error Topic
  stompClient.subscribe(`/topic/pipeline/${pid}/error`, (msg) => {
    const dto = JSON.parse(msg.body);
    renderErrorSplitView(dto);
  });

  // 4. Source Stream Topic (for live code viewer)
  stompClient.subscribe(`/topic/pipeline/${pid}/source`, (msg) => {
    const dto = JSON.parse(msg.body);
    renderSourceFile(dto);
  });

  // 5. Build Candidates Topic (artifact selection modal)
  stompClient.subscribe(`/topic/pipeline/${pid}/candidates`, (msg) => {
    const dto = JSON.parse(msg.body);
    showBuildCandidatesModal(dto.candidates, dto.pipelineId);
  });

  appendLog('SYSTEM', `Subscribed to /topic/pipeline/${pid}/*`, 0, false);
}
