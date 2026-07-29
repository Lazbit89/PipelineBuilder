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

    if (!ok) {
      let errorMsg = 'An error occurred while processing your request.';
      if (typeof data === 'object' && data !== null) {
        errorMsg = data.message || data.error || errorMsg;
      } else if (typeof data === 'string' && data.length > 0) {
        errorMsg = data;
      }
      const isTierLock = errorMsg.includes('🔒') || errorMsg.toLowerCase().includes('tier') || errorMsg.toLowerCase().includes('locked');
      if (typeof showCustomErrorModal === 'function') {
        showCustomErrorModal(
          isTierLock ? '🔒 Tier Restriction & Feature Lock' : `Request Failed (HTTP ${response.status})`,
          errorMsg,
          isTierLock
        );
      }
    }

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

    if (typeof showToastNotification === 'function') {
      showToastNotification(`Network connection failed: ${err.message}`, 'error', 'Network Error');
    }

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

  // SSH / Network fields (Pro Tier)
  const sshHost       = document.getElementById('sshHost')?.value?.trim() || '';
  const sshPort       = parseInt(document.getElementById('sshPort')?.value || '22', 10);
  const sshUser       = document.getElementById('sshUser')?.value?.trim() || '';
  const sshPassword   = document.getElementById('sshPassword')?.value || '';
  const sshRemotePath = document.getElementById('sshRemotePath')?.value?.trim() || '';
  const p2pDeviceId   = document.getElementById('targetP2pDeviceId')?.value?.trim() || '';

  if (transferStrategy === 'LOCAL' && !localMovePath) {
    if (typeof showCustomErrorModal === 'function') {
      showCustomErrorModal('Local Destination Path Required', 'Select a local destination folder before creating a LOCAL pipeline.');
    } else {
      showToastNotification('Select a local destination folder before creating a LOCAL pipeline.', 'warning');
    }
    if (btn) { btn.disabled = false; btn.innerHTML = '<i class="fa-solid fa-hammer"></i> Create Pipeline & Open Dashboard'; }
    return;
  }

  const payload = {
    name, repositoryUrl, branch, buildToolType, transferStrategy, localMovePath,
    sshHost, sshPort, sshUser, sshPassword, sshRemotePath, p2pDeviceId
  };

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
    if (typeof showToastNotification === 'function') {
      showToastNotification(`Pipeline "${name}" created successfully!`, 'success', 'Pipeline Created');
    }

    if (typeof loadRecentPipelines === 'function') {
      loadRecentPipelines();
    }

    // Switch to new pipeline's detail view after short delay
    setTimeout(() => selectRecentPipeline(newId), 800);

  } else {
    const errorMsg = result?.data?.message || (result ? `HTTP ${result.status}` : 'No response from server');
    if (statusBadge) { statusBadge.textContent = 'ERROR'; statusBadge.className = 'status-pill error'; }
    if (responseBox) responseBox.textContent = result?.data ? JSON.stringify(result.data, null, 2) : 'No response';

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
  sessionStorage.setItem('just_logged_out', 'true');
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

/* ── My GitHub Repos ── */
let allMyRepos = [];

async function loadMyGithubRepos() {
  const refreshBtn = document.getElementById('repoRefreshBtn');
  const placeholder = document.getElementById('repoListPlaceholder');
  const repoListEl = document.getElementById('repoList');

  if (refreshBtn) {
    refreshBtn.disabled = true;
    refreshBtn.innerHTML = '<i class="fa-solid fa-spinner fa-spin"></i>';
  }
  if (placeholder) placeholder.style.display = 'none';
  if (repoListEl) {
    repoListEl.style.display = 'flex';
    repoListEl.innerHTML = '<div class="repo-loading"><i class="fa-solid fa-spinner fa-spin"></i><span>Loading repositories...</span></div>';
  }

  const result = await sendRequest('/api/v1/pipelines/github/my-repos', 'GET');

  if (refreshBtn) {
    refreshBtn.disabled = false;
    refreshBtn.innerHTML = '<i class="fa-solid fa-rotate-right"></i>';
  }

  if (result?.ok && result.data?.data) {
    try {
      const repos = JSON.parse(result.data.data);
      allMyRepos = repos;
      renderRepoList(repos);
    } catch (e) {
      showRepoError('Failed to parse repositories');
    }
  } else {
    const msg = result?.data?.message || 'Sign in to fetch your repositories';
    showRepoError(msg);
  }
}

function renderRepoList(repos) {
  const repoListEl = document.getElementById('repoList');
  const placeholder = document.getElementById('repoListPlaceholder');

  if (!repoListEl) return;

  if (!repos || repos.length === 0) {
    repoListEl.style.display = 'none';
    if (placeholder) {
      placeholder.style.display = 'flex';
      placeholder.querySelector('p').textContent = 'No repositories found';
    }
    return;
  }

  repoListEl.style.display = 'flex';
  if (placeholder) placeholder.style.display = 'none';

  repoListEl.innerHTML = repos.map(repo => {
    const lang = repo.language || '';
    const isPrivate = repo.private;
    const updatedAt = repo.updated_at ? new Date(repo.updated_at).toLocaleDateString('ko-KR') : '';
    const stars = repo.stargazers_count || 0;
    return `
      <div class="repo-item" onclick="selectMyRepo('${repo.clone_url}', '${repo.name}', '${repo.default_branch || 'main'}')" title="${repo.description || repo.name}">
        <div class="repo-item-icon">
          <i class="fa-solid fa-${isPrivate ? 'lock' : 'book-open'}"></i>
        </div>
        <div class="repo-item-info">
          <div class="repo-item-name">${repo.name}</div>
          <div class="repo-item-meta">
            ${lang ? `<span class="repo-lang-dot"></span><span>${lang}</span>` : ''}
            ${stars > 0 ? `<span><i class="fa-solid fa-star"></i> ${stars}</span>` : ''}
            <span>${updatedAt}</span>
          </div>
        </div>
        <div class="repo-item-badge ${isPrivate ? 'private' : 'public'}">${isPrivate ? 'Private' : 'Public'}</div>
      </div>`;
  }).join('');
}

function showRepoError(msg) {
  const repoListEl = document.getElementById('repoList');
  const placeholder = document.getElementById('repoListPlaceholder');

  if (repoListEl) {
    repoListEl.style.display = 'flex';
    repoListEl.innerHTML = `<div class="repo-error"><i class="fa-solid fa-circle-exclamation"></i><span>${msg}</span></div>`;
  }
  if (placeholder) placeholder.style.display = 'none';
}

function selectMyRepo(cloneUrl, repoName, defaultBranch) {
  const repoInput = document.getElementById('newPipelineRepo');
  const branchInput = document.getElementById('newPipelineBranch');
  const nameInput = document.getElementById('newPipelineName');
  const badge = document.getElementById('repoSourceBadge');
  const branchBadge = document.getElementById('branchDetectBadge');

  if (repoInput) repoInput.value = cloneUrl;
  if (branchInput) branchInput.value = defaultBranch || 'main';
  if (nameInput && (!nameInput.value || nameInput.value === 'My App Pipeline')) {
    nameInput.value = repoName;
  }
  if (badge) badge.style.display = 'inline-flex';
  if (branchBadge) branchBadge.innerText = `✓ Detected (${defaultBranch || 'main'})`;

  // Highlight selected repo item
  document.querySelectorAll('.repo-item').forEach(el => el.classList.remove('selected'));
  const items = document.querySelectorAll('.repo-item');
  items.forEach(el => {
    if (el.querySelector('.repo-item-name')?.textContent === repoName) {
      el.classList.add('selected');
    }
  });

  appendLog('SYSTEM', `Repository selected: ${repoName} (${cloneUrl})`, 0, false);
}

function filterRepoList(query) {
  const filtered = query
    ? allMyRepos.filter(r =>
        r.name.toLowerCase().includes(query.toLowerCase()) ||
        (r.description || '').toLowerCase().includes(query.toLowerCase()))
    : allMyRepos;
  renderRepoList(filtered);
}

async function updateUserTierApi(tier) {
  const host = document.getElementById('wsHostInput').value.trim();
  const fullUrl = `${host}/api/v1/users/tier?tier=${tier}`;
  try {
    const res = await fetch(fullUrl, { method: 'PATCH' });
    if (!res.ok) throw new Error(`HTTP ${res.status}`);
    const data = await res.json();
    return data;
  } catch (err) {
    console.error('Failed to update user tier:', err);
    return null;
  }
}

async function scanNearbyDevices() {
  const result = await sendRequest('/api/v1/devices/scan', 'GET');
  if (result && result.ok && Array.isArray(result.data)) {
    return result.data;
  }
  return [];
}
