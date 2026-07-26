/* ── api.js ── */

async function sendRequest(url, method, body = null) {
  const startTime = performance.now();
  const host = document.getElementById('wsHostInput').value.trim();
  const fullUrl = `${host}${url}`;

  const options = { method, headers: { 'Content-Type': 'application/json' } };
  if (body) options.body = JSON.stringify(body);

  try {
    const response = await fetch(fullUrl, options);
    const elapsed  = Math.round(performance.now() - startTime);
    const ok       = response.ok;

    // Update API Tools inspector
    const badge   = document.getElementById('httpStatusBadge');
    const elapsed2= document.getElementById('elapsedTimeBadge');
    if (badge) {
      badge.style.display = 'inline-block';
      badge.textContent   = `${response.status} ${response.statusText}`;
      badge.className     = `status-pill ${ok ? 'success' : 'error'}`;
    }
    if (elapsed2) elapsed2.textContent = `${elapsed} ms`;

    const ct = response.headers.get('content-type') || '';
    const data = ct.includes('application/json') ? await response.json() : await response.text();

    const box = document.getElementById('jsonResponseBox');
    if (box) box.textContent = typeof data === 'object' ? JSON.stringify(data, null, 2) : data;

    return { ok, status: response.status, data };
  } catch (err) {
    const elapsed = Math.round(performance.now() - startTime);
    const badge   = document.getElementById('httpStatusBadge');
    const elapsed2= document.getElementById('elapsedTimeBadge');
    if (badge) {
      badge.style.display = 'inline-block';
      badge.textContent   = 'NETWORK ERROR';
      badge.className     = 'status-pill error';
    }
    if (elapsed2) elapsed2.textContent = `${elapsed} ms`;

    const box = document.getElementById('jsonResponseBox');
    if (box) box.textContent = `Network error: ${err.message}`;

    return null;
  }
}

/* ── Create Pipeline ── */
async function executeCreatePipeline() {
  const btn = document.getElementById('createPipelineBtn');
  if (btn) { btn.disabled = true; btn.innerHTML = '<i class="fa-solid fa-spinner fa-spin"></i> Creating…'; }

  const name            = document.getElementById('newPipelineName')?.value  || 'New Pipeline';
  const repositoryUrl   = document.getElementById('newPipelineRepo')?.value   || '';
  const branch          = document.getElementById('newPipelineBranch')?.value || 'main';
  const buildToolType   = document.getElementById('newPipelineTool')?.value   || 'GRADLE';
  const transferStrategy= document.getElementById('newPipelineTransfer')?.value || 'LOCAL';

  const localMovePath = document.getElementById('customLocalPath')?.value?.trim() || '';

  if (transferStrategy === 'LOCAL' && !localMovePath) {
    alert('Select a local destination folder before creating a LOCAL pipeline.');
    if (btn) { btn.disabled = false; btn.innerHTML = '<i class="fa-solid fa-hammer"></i> Create Pipeline & Open Dashboard'; }
    return;
  }

  const payload = { name, repositoryUrl, branch, buildToolType, transferStrategy, localMovePath };

  const result = await sendRequest('/api/v1/pipelines', 'POST', payload);

  // Show response on Create page
  const createResponse = document.getElementById('createResponse');
  const statusBadge    = document.getElementById('createStatusBadge');
  const elapsedBadge   = document.getElementById('createElapsed');
  const responseBox    = document.getElementById('createResponseBox');

  if (createResponse) createResponse.style.display = 'block';

  if (result && result.ok && result.data?.data) {
    const newId = result.data.data;

    if (statusBadge) { statusBadge.textContent = `${result.status} OK`; statusBadge.className = 'status-pill success'; }
    if (responseBox) responseBox.textContent = JSON.stringify(result.data, null, 2);

    // Update global pipeline ID
    const idInput = document.getElementById('pipelineIdInput');
    if (idInput) {
      idInput.value = newId;
      idInput.dispatchEvent(new Event('change'));
    }

    appendLog('PIPELINE', `✓ Pipeline created — ID: ${newId}. Loading dashboard…`, 0, false);

    if (typeof loadRecentPipelines === 'function') {
      loadRecentPipelines();
    }

    // Switch to Dashboard after short delay
    setTimeout(() => switchTab('dashboard'), 800);

  } else {
    const errorMsg = result?.data?.message || (result ? `HTTP ${result.status}` : 'No response from server');
    if (statusBadge) { statusBadge.textContent = 'ERROR'; statusBadge.className = 'status-pill error'; }
    if (responseBox) responseBox.textContent = result?.data ? JSON.stringify(result.data, null, 2) : 'No response';

    alert(`Pipeline creation failed: ${errorMsg}`);
    appendLog('PIPELINE', `✗ Pipeline creation failed — ${errorMsg}`, 0, true);
  }

  if (btn) { btn.disabled = false; btn.innerHTML = '<i class="fa-solid fa-hammer"></i> Create Pipeline & Open Dashboard'; }
}

/* ── Other API calls ── */
function executeClearCache() {
  const rebuild = document.getElementById('cacheRebuildSelect')?.value;
  sendRequest(`/api/v1/pipelines/${currentPipelineId}/clear-cache?rebuild=${rebuild}`, 'POST');
}

async function pickLocalDestination() {
  const btn = document.querySelector('.path-browse-btn');
  if (btn) {
    btn.disabled = true;
    btn.innerHTML = '<i class="fa-solid fa-spinner fa-spin"></i>';
  }

  const result = await sendRequest('/api/v1/pipelines/local-destination/pick', 'GET');
  if (result?.data?.success && result.data.data) {
    const input = document.getElementById('customLocalPath');
    if (input) input.value = result.data.data;
    appendLog('SYSTEM', `Local artifact destination selected: ${result.data.data}`, 0, false);
  } else {
    const msg = result?.data?.message || 'Folder selection cancelled.';
    appendLog('SYSTEM', msg, 0, true);
  }

  if (btn) {
    btn.disabled = false;
    btn.innerHTML = '<i class="fa-solid fa-folder-open"></i>';
  }
}

function executeAiFix() {
  const className = encodeURIComponent(document.getElementById('aiClassName')?.value || '');
  const lineNo    = document.getElementById('aiLineNumber')?.value || 0;
  const rawLog    = encodeURIComponent(document.getElementById('aiRawLog')?.value || '');
  const snippet   = ['public void parse() {', '    int result = 100 / 0;', '}'];
  sendRequest(`/api/v1/pipelines/${currentPipelineId}/ai-fix?className=${className}&lineNumber=${lineNo}&rawLog=${rawLog}`, 'POST', snippet);
}

async function executeArtifactTransfer() {
  const strategy = document.getElementById('transferStrategySelect')?.value;
  const target   = encodeURIComponent(document.getElementById('targetDeviceId')?.value || '');
  const result = await sendRequest(`/api/v1/pipelines/${currentPipelineId}/artifacts/transfer?strategy=${strategy}&targetDeviceId=${target}`, 'POST');
  if (result?.ok && result.data?.downloadUrl) {
    appendLog('TRANSFER', `Artifact ready: ${result.data.downloadUrl}`, 0, false);
  }
}

function executeGetUserInfo() {
  sendRequest('/api/v1/users/me', 'GET');
}

function executeDownloadArtifact() {
  const host = document.getElementById('wsHostInput')?.value.trim() || '';
  window.open(`${host}/api/v1/pipelines/${currentPipelineId}/artifacts/download`, '_blank');
}

async function fetchGithubDefaultBranch(repoUrl) {
  if (!repoUrl) return 'main';
  const enc = encodeURIComponent(repoUrl);
  const result = await sendRequest(`/api/v1/pipelines/github/default-branch?repoUrl=${enc}`, 'GET');
  if (result && result.ok && result.data?.data) {
    return result.data.data;
  }
  return 'main';
}

function executeLogout() {
  localStorage.removeItem('pipelinebuilder_github_user');
  sessionStorage.removeItem('session_authenticated');
  const host = document.getElementById('wsHostInput')?.value.trim() || '';
  window.location.href = `${host}/logout`;
}

async function triggerRunPipeline(pipelineId = null) {
  const targetId = pipelineId || currentPipelineId;
  const btn = document.getElementById('btnRunPipeline');
  
  if (isPipelineRunningGlobal) {
    appendLog('SYSTEM', `Cancelling pipeline ID: ${targetId}...`, 0, false);
    if (btn) {
      btn.disabled = true;
      btn.innerHTML = '<i class="fa-solid fa-spinner fa-spin"></i> Cancelling…';
    }
    const result = await sendRequest(`/api/v1/pipelines/${targetId}/stop`, 'POST');
    if (btn) btn.disabled = false;
    if (result && result.ok) {
      appendLog('SYSTEM', `✓ Pipeline cancellation request sent.`, 0, false);
    }
  } else {
    appendLog('SYSTEM', `Manually triggering execution for pipeline ID: ${targetId}`, 0, false);
    if (typeof resetCodeViewer === 'function') {
      resetCodeViewer();
    }
    if (btn) {
      btn.disabled = true;
      btn.innerHTML = '<i class="fa-solid fa-spinner fa-spin"></i> Running…';
    }
    const result = await sendRequest(`/api/v1/pipelines/${targetId}/run`, 'POST');
    if (btn) btn.disabled = false;
    if (result && result.ok) {
      appendLog('SYSTEM', `✓ Pipeline execution started.`, 0, false);
    }
  }
}

async function apiRenamePipeline(pipelineId, newName) {
  const result = await sendRequest(`/api/v1/pipelines/${pipelineId}?name=${encodeURIComponent(newName)}`, 'PUT');
  return result && result.ok;
}

async function apiDeletePipeline(pipelineId) {
  const result = await sendRequest(`/api/v1/pipelines/${pipelineId}`, 'DELETE');
  return result && result.ok;
}

async function fetchPipelines() {
  const result = await sendRequest('/api/v1/pipelines', 'GET');
  if (result && result.ok && Array.isArray(result.data?.data)) {
    return result.data.data;
  }
  return [];
}
