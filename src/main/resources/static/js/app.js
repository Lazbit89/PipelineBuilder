/* ── app.js ── */
let currentPipelineId = 1;

document.addEventListener('DOMContentLoaded', () => {
  // 1. Mandatory GitHub Auth Overlay Initialization
  if (typeof initGithubAuthOverlay === 'function') {
    initGithubAuthOverlay();
  }

  // 2. Initialize Node Timeline
  renderVerticalNodes();
  updateSubscribedTopicLabel();
  
  // 3. Initialize Network Screen & Profile badges
  updateSidebarProfile();
  updateNetworkView();
  if (typeof loadRecentPipelines === 'function') {
    loadRecentPipelines();
  }

  // Auto connect STOMP on startup
  if (typeof connectStomp === 'function') {
    connectStomp();
  }

  // 4. Pipeline ID change → re-subscribe
  document.getElementById('pipelineIdInput')?.addEventListener('change', (e) => {
    currentPipelineId = parseInt(e.target.value) || 1;
    updateSubscribedTopicLabel();
    if (typeof stompClient !== 'undefined' && stompClient?.connected) {
      reSubscribeTopics();
    }
  });
});
