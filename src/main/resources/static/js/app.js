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

  // 4. Pipeline ID change → re-subscribe
  document.getElementById('pipelineIdInput')?.addEventListener('change', (e) => {
    currentPipelineId = parseInt(e.target.value) || 1;
    updateSubscribedTopicLabel();
    if (typeof stompClient !== 'undefined' && stompClient?.connected) {
      reSubscribeTopics();
    }
  });

  // 5. Sync path dropdown default
  const dropdown = document.getElementById('localPathDropdown');
  if (dropdown) dropdown.dispatchEvent(new Event('change'));
});
