/* ── app.js ── */
let currentPipelineId = 1;

document.addEventListener('DOMContentLoaded', () => {
  renderVerticalNodes();
  updateSubscribedTopicLabel();

  // Pipeline ID change → re-subscribe
  document.getElementById('pipelineIdInput')?.addEventListener('change', (e) => {
    currentPipelineId = parseInt(e.target.value) || 1;
    updateSubscribedTopicLabel();
    if (typeof stompClient !== 'undefined' && stompClient?.connected) {
      reSubscribeTopics();
    }
  });

  // Sync path dropdown default
  const dropdown = document.getElementById('localPathDropdown');
  if (dropdown) dropdown.dispatchEvent(new Event('change'));
});
