const PIPELINE_STEPS = [
  { id: 'FIND_BUILD',        name: 'Find Build File',   icon: 'fa-magnifying-glass',   desc: 'Locating build descriptor' },
  { id: 'FETCH_SOURCE',      name: 'Fetch Source',      icon: 'fa-code-branch',        desc: 'Pulling from repository' },
  { id: 'PARSE_BUILD_SCRIPT',name: 'Parse Script',      icon: 'fa-file-code',          desc: 'Parsing build definitions' },
  { id: 'COMPILE',           name: 'Compile',           icon: 'fa-hammer',             desc: 'Compiling source files' },
  { id: 'BUILD',             name: 'Build Package',     icon: 'fa-box-open',           desc: 'Assembling release artifact' },
  { id: 'TRANSFER_ARTIFACT', name: 'Transfer Artifact', icon: 'fa-paper-plane',        desc: 'P2P / Storage transfer' },
  { id: 'RELOAD',            name: 'Reload Pipeline',   icon: 'fa-rotate',             desc: 'Refreshing environment' }
];

let currentStepIndex = 0;
let logLineCount = 0;
let currentTier = 'Freemium'; // 'Freemium' or 'Pro'
let isPipelineRunningGlobal = false;
let scannedDevices = [];
let selectedDeviceNode = null;
let repoBranchDebounceTimer = null;

// User Profile Data (Synced from GitHub OAuth / LocalCache)
let currentUserData = {
  id: 1001,
  githubId: 8940214,
  username: 'lazberry',
  email: 'lazberry@github.com',
  avatarUrl: 'https://github.com/identicons/lazberry.png',
  role: 'DEVELOPER',
  tier: 'Freemium',
  buildCredits: 300
};

// Actual discovered list of devices

/* ─── Custom UI Notification & Toast System ─── */
function showToastNotification(message, type = 'error', title = null, duration = 5000, actionLabel = null, actionCallback = null) {
  const container = document.getElementById('toastContainer');
  if (!container) return;

  const isTierLock = message && (message.includes('🔒') || message.toLowerCase().includes('tier') || message.toLowerCase().includes('locked') || message.toLowerCase().includes('pro'));
  
  const toast = document.createElement('div');
  toast.className = `app-toast ${type}`;

  const iconMap = {
    error: isTierLock ? 'fa-lock' : 'fa-circle-xmark',
    warning: 'fa-triangle-exclamation',
    success: 'fa-circle-check',
    info: 'fa-circle-info'
  };

  const defaultTitle = isTierLock ? '🔒 Feature Locked (Tier Restriction)' : (type === 'error' ? 'Execution Error' : type.toUpperCase());

  toast.innerHTML = `
    <i class="fa-solid ${iconMap[type] || 'fa-circle-info'} toast-icon"></i>
    <div class="toast-content">
      <div class="toast-title">${title || defaultTitle}</div>
      <div class="toast-message">${message}</div>
      ${isTierLock ? `<button class="toast-action-btn" onclick="openPricingModal()"><i class="fa-solid fa-crown"></i> Upgrade Plan</button>` : ''}
      ${actionLabel && actionCallback ? `<button class="toast-action-btn" id="toastActionBtn"><i class="fa-solid fa-arrow-right"></i> ${actionLabel}</button>` : ''}
    </div>
    <button class="toast-close" onclick="this.parentElement.remove()"><i class="fa-solid fa-xmark"></i></button>
  `;

  if (actionLabel && actionCallback) {
    const actionBtn = toast.querySelector('#toastActionBtn');
    if (actionBtn) {
      actionBtn.addEventListener('click', () => {
        actionCallback();
        toast.remove();
      });
    }
  }

  container.appendChild(toast);

  if (duration > 0) {
    setTimeout(() => {
      if (toast.parentElement) {
        toast.style.opacity = '0';
        toast.style.transform = 'translateX(40px)';
        setTimeout(() => toast.remove(), 250);
      }
    }, duration);
  }
}

function showCustomErrorModal(title, message, isTierRestriction = false) {
  const modal = document.getElementById('feedbackErrorModal');
  if (!modal) {
    showToastNotification(message, 'error', title);
    return;
  }

  const titleEl = document.getElementById('feedbackModalTitle');
  const subEl = document.getElementById('feedbackModalSubtitle');
  const msgEl = document.getElementById('feedbackModalMessage');
  const iconWrap = document.getElementById('feedbackModalIcon');
  const upgradeBtn = document.getElementById('feedbackModalUpgradeBtn');

  const checkTier = isTierRestriction || (message && (message.includes('🔒') || message.toLowerCase().includes('tier') || message.toLowerCase().includes('locked')));

  if (titleEl) titleEl.textContent = title || (checkTier ? '🔒 Feature Locked (Tier Mismatch)' : 'Request / Process Failed');
  if (subEl) subEl.textContent = checkTier ? 'Upgrade your subscription tier to unlock this feature' : 'System error details and feedback';
  if (msgEl) msgEl.textContent = message || 'An unexpected error occurred.';

  if (iconWrap) {
    if (checkTier) {
      iconWrap.className = 'feedback-icon-wrap tier-lock';
      iconWrap.innerHTML = '<i class="fa-solid fa-lock"></i>';
    } else {
      iconWrap.className = 'feedback-icon-wrap';
      iconWrap.innerHTML = '<i class="fa-solid fa-triangle-exclamation"></i>';
    }
  }

  if (upgradeBtn) {
    upgradeBtn.style.display = checkTier ? 'inline-flex' : 'none';
  }

  modal.style.display = 'flex';
}

function closeFeedbackErrorModal() {
  const modal = document.getElementById('feedbackErrorModal');
  if (modal) modal.style.display = 'none';
}


/* ─── GitHub Mandatory Auth Overlay ─── */
async function initGithubAuthOverlay() {
  const overlay = document.getElementById('githubAuthOverlay');
  if (!overlay) return;

  // 1. If session is already authenticated (e.g. page refresh), hide overlay immediately
  if (sessionStorage.getItem('session_authenticated') === 'true') {
    overlay.style.display = 'none';
    // Silently refresh user data in the background
    try {
      const host = document.getElementById('wsHostInput')?.value.trim() || '';
      const res = await fetch(`${host}/api/v1/users/me`);
      if (res.ok) {
        const body = await res.json();
        if (body.success && body.data) {
          currentUserData = { ...currentUserData, ...body.data };
          localStorage.setItem('pipelinebuilder_github_user', JSON.stringify(currentUserData));
          updateSidebarProfile();
        }
      }
    } catch (e) {
      console.warn("Silent background user refresh failed", e);
    }
    return;
  }

  // 2. Always show the overlay on first load/new tab
  overlay.style.display = 'flex';

  // 3. Query backend to check if the user is already authenticated with a valid session cookie
  try {
    const host = document.getElementById('wsHostInput')?.value.trim() || '';
    const res = await fetch(`${host}/api/v1/users/me`);
    if (res.ok) {
      const body = await res.json();
      if (body.success && body.data) {
        // Already authenticated on backend! Save profile, skip overlay
        currentUserData = { ...currentUserData, ...body.data };
        localStorage.setItem('pipelinebuilder_github_user', JSON.stringify(currentUserData));
        sessionStorage.setItem('session_authenticated', 'true');
        overlay.style.display = 'none';
        updateSidebarProfile();
        appendLog('AUTH', `Automatically verified active session for ${currentUserData.username}`, 0, false);
        return;
      }
    }
  } catch (e) {
    console.warn("Initial backend session check failed", e);
  }

  // 4. Fallback: Check if device has cached user profile for rendering the card
  const cached = localStorage.getItem('pipelinebuilder_github_user');
  const mainBtn = document.getElementById('mainGithubLoginBtn');
  const justLoggedOut = sessionStorage.getItem('just_logged_out') === 'true';

  if (justLoggedOut) {
    sessionStorage.removeItem('just_logged_out');
    if (mainBtn) {
      mainBtn.innerHTML = '<i class="fa-brands fa-github"></i> Sign in with GitHub OAuth';
      mainBtn.onclick = () => redirectToGithubOAuth('select_account');
    }
  } else if (cached) {
    try {
      const user = JSON.parse(cached);
      currentUserData = { ...currentUserData, ...user };

      const cachedContainer = document.getElementById('cachedUserContainer');
      const cachedUsername = document.getElementById('cachedUsername');
      const cachedGithubId = document.getElementById('cachedGithubId');
      const cachedBtnLabel = document.getElementById('cachedUserBtnLabel');
      const cachedAvatar = document.getElementById('cachedAvatar');

      if (cachedContainer) cachedContainer.style.display = 'flex';
      if (cachedUsername) cachedUsername.innerText = user.username || 'GitHub Developer';
      if (cachedGithubId) cachedGithubId.innerText = `GitHub ID: #${user.githubId || 'Unknown'}`;
      if (cachedBtnLabel) cachedBtnLabel.innerText = user.username || 'User';

      if (cachedAvatar && user.avatarUrl) {
        cachedAvatar.innerHTML = `<img src="${user.avatarUrl}" alt="Avatar">`;
      }

      if (mainBtn) {
        mainBtn.innerHTML = '<i class="fa-brands fa-github"></i> Sign in with a different account';
        mainBtn.onclick = () => redirectToGithubOAuth('select_account');
      }
    } catch (e) {
      console.warn('Failed to parse cached user', e);
    }
  } else {
    if (mainBtn) {
      mainBtn.innerHTML = '<i class="fa-brands fa-github"></i> Sign in with GitHub OAuth';
      mainBtn.onclick = () => redirectToGithubOAuth();
    }
  }

  updateSidebarProfile();
}

async function confirmReAuth() {
  const overlay = document.getElementById('githubAuthOverlay');
  
  // Verify with backend first
  try {
    const host = document.getElementById('wsHostInput')?.value.trim() || '';
    const res = await fetch(`${host}/api/v1/users/me`);
    if (res.ok) {
      const body = await res.json();
      if (body.success && body.data) {
        currentUserData = { ...currentUserData, ...body.data };
        localStorage.setItem('pipelinebuilder_github_user', JSON.stringify(currentUserData));
        sessionStorage.setItem('session_authenticated', 'true');
        if (overlay) overlay.style.display = 'none';
        updateSidebarProfile();
        appendLog('AUTH', `GitHub OAuth verified for ${currentUserData.username}`, 0, false);
        return;
      }
    }
  } catch (e) {
    console.error("Verification during re-auth failed", e);
  }

  // If not authenticated or backend check fails, redirect to OAuth login
  appendLog('AUTH', `Session expired. Redirecting to GitHub OAuth login...`, 0, true);
  setTimeout(redirectToGithubOAuth, 800);
}

function redirectToGithubOAuth(prompt = '') {
  const host = document.getElementById('wsHostInput')?.value.trim() || '';
  let url = `${host}/oauth2/authorization/github`;
  if (prompt) {
    url += `?prompt=${encodeURIComponent(prompt)}`;
  }
  window.location.href = url;
}

/* ─── In-App GitHub Profile Modal ─── */
function openGithubProfileModal() {
  const modal = document.getElementById('githubProfileModal');
  if (!modal) return;

  const tier = currentUserData.tier || currentTier || 'Freemium';
  const maxTokens = tier === 'Pro' ? 100 : (tier === 'UltimatePro' ? 300 : 25);
  const credits = currentUserData.buildCredits !== undefined && currentUserData.buildCredits !== null ? currentUserData.buildCredits : maxTokens;

  document.getElementById('modalUsername').innerText = currentUserData.username || 'GitHub User';
  document.getElementById('modalGithubHandle').innerText = `@${currentUserData.username || 'user'}`;
  document.getElementById('modalGithubId').innerText = `#${currentUserData.githubId || '1001'}`;
  document.getElementById('modalEmail').innerText = currentUserData.email || 'user@github.com';
  document.getElementById('modalRole').innerText = currentUserData.role || 'DEVELOPER';
  document.getElementById('modalTier').innerText = tier;
  document.getElementById('modalCredits').innerText = `${credits} / ${maxTokens}`;

  const avatar = document.getElementById('modalAvatar');
  if (avatar) {
    if (currentUserData.avatarUrl) {
      avatar.innerHTML = `<img src="${currentUserData.avatarUrl}" alt="Avatar">`;
    } else {
      avatar.innerHTML = `<i class="fa-brands fa-github"></i>`;
    }
  }

  modal.style.display = 'flex';
}

function closeGithubProfileModal(e) {
  if (e && e.target !== e.currentTarget) return;
  const modal = document.getElementById('githubProfileModal');
  if (modal) modal.style.display = 'none';
}

/* ─── Pricing & Subscription Tier Modal ─── */
function openPricingModal() {
  const modal = document.getElementById('pricingModal');
  if (!modal) return;
  updatePricingCardsUI();
  modal.style.display = 'flex';
}

function closePricingModal() {
  const modal = document.getElementById('pricingModal');
  if (modal) modal.style.display = 'none';
}

function updatePricingCardsUI() {
  const tier = currentUserData.tier || currentTier || 'Freemium';
  ['Freemium', 'Pro', 'UltimatePro'].forEach(t => {
    const card = document.getElementById(`planCard${t}`);
    const btn = document.getElementById(`btnSelect${t}`);
    if (card && btn) {
      if (t.toLowerCase() === tier.toLowerCase()) {
        card.classList.add('active-plan');
        btn.disabled = true;
        btn.innerText = 'Current Plan';
      } else {
        card.classList.remove('active-plan');
        btn.disabled = false;
        btn.innerText = t === 'Freemium' ? 'Downgrade to Free' : `Upgrade to ${t === 'UltimatePro' ? 'Ultimate Pro' : 'Pro'}`;
      }
    }
  });
}

async function selectTierPlan(tierName) {
  appendLog('SYSTEM', `Requesting subscription change to ${tierName}...`, 0, false);
  const result = await updateUserTierApi(tierName);
  if (result && result.status === 200 && result.data) {
    currentTier = result.data.tier;
    currentUserData.tier = result.data.tier;
    currentUserData.buildCredits = result.data.buildCredits;
    localStorage.setItem('pipelinebuilder_github_user', JSON.stringify(currentUserData));
    
    updatePricingCardsUI();
    closePricingModal();
    appendLog('SUCCESS', `Successfully updated subscription to ${tierName}! Tokens: ${result.data.buildCredits}`, 0, false);
    showToastNotification(`Subscribed to ${tierName} Plan! (${result.data.buildCredits} Monthly Tokens unlocked)`, 'success', '🎉 Tier Updated!');
  } else {
    appendLog('ERROR', `Failed to update tier: ${result?.message || 'Server error'}`, 0, true);
    showCustomErrorModal('Tier Update Failed', result?.message || 'Server error occurred while updating subscription tier.');
  }
}

/* ─── Auto Branch Resolution ─── */
function handleRepoUrlInput(repoUrl) {
  clearTimeout(repoBranchDebounceTimer);
  const badge = document.getElementById('branchDetectBadge');
  if (badge) badge.innerText = 'Detecting...';

  repoBranchDebounceTimer = setTimeout(async () => {
    if (!repoUrl || repoUrl.length < 10) {
      if (badge) badge.innerText = '';
      return;
    }
    const branchInput = document.getElementById('newPipelineBranch');
    if (typeof fetchGithubDefaultBranch === 'function') {
      const resolvedBranch = await fetchGithubDefaultBranch(repoUrl);
      if (branchInput) branchInput.value = resolvedBranch;
      if (badge) badge.innerText = `✓ Detected (${resolvedBranch})`;
    }
  }, 600);
}

/* ─── Tab Navigation ─── */
function switchTab(tabName, skipOverviewReset = false) {
  document.querySelectorAll('.sidebar-nav .nav-btn').forEach(b => b.classList.remove('active'));
  document.querySelectorAll('.page').forEach(p => p.classList.remove('active'));

  const btn = document.getElementById('tab-' + tabName);
  const page = document.getElementById('page-' + tabName);
  if (btn) btn.classList.add('active');
  if (page) page.classList.add('active');

  const titleEl = document.getElementById('currentPageTitle');
  if (titleEl) {
    const titles = {
      'network': 'Device Network Map',
      'dashboard': 'CI/CD Pipeline Dashboard',
      'create': 'Create New Pipeline',
      'api': 'API Diagnostic Tools'
    };
    titleEl.innerHTML = `<i class="${btn.querySelector('i').className}"></i> ${titles[tabName] || tabName}`;
  }

  if (tabName === 'network') {
    updateNetworkView();
  } else if (tabName === 'dashboard') {
    if (!skipOverviewReset) {
      showDashboardOverview();
    }
  }
}

/* ─── Mode & Tier Handling ─── */
function setTier(tier) {
  currentTier = tier;
  currentUserData.tier = tier;
  updateSidebarProfile();
  updateNetworkView();

  const transferSelect = document.getElementById('newPipelineTransfer');
  if (transferSelect) {
    transferSelect.value = (tier === 'Pro') ? 'BLUETOOTH_P2P' : 'LOCAL';
  }

  appendLog('SYSTEM', `Operation Tier changed to: ${tier}`, 0, false);
}

function toggleTier() {
  const nextTier = (currentTier === 'Freemium') ? 'Pro' : 'Freemium';
  setTier(nextTier);
}

function updateSidebarProfile() {
  const badge = document.getElementById('profileTierBadge');
  const usernameEl = document.getElementById('profileUsername');
  const avatarEl = document.getElementById('sidebarAvatar');
  const card = document.querySelector('.sidebar-profile');

  if (usernameEl) usernameEl.innerText = currentUserData.username || 'Developer';
  if (badge) {
    badge.innerText = currentTier === 'Pro' ? 'Pro Tier Active' : 'Freemium Tier';
    badge.className = `profile-tier ${currentTier === 'Pro' ? 'pro-tier-active' : ''}`;
  }
  if (avatarEl && currentUserData.avatarUrl) {
    avatarEl.innerHTML = `<img src="${currentUserData.avatarUrl}" style="width:100%;height:100%;object-fit:cover;border-radius:50%;" alt="Avatar">`;
  }
  if (card) {
    card.style.borderLeft = (currentTier === 'Pro') ? '4px solid var(--pro-color)' : 'none';
  }
}

function updateNetworkView() {
  const selectView = document.getElementById('modeSelectionView');
  const mindmapView = document.getElementById('networkMindmapView');

  if (currentTier === 'Pro') {
    if (selectView) selectView.style.display = 'none';
    if (mindmapView) mindmapView.style.display = 'flex';
    if (scannedDevices.length === 0) {
      triggerDeviceScan();
    } else {
      renderMindmap();
    }
  } else {
    if (selectView) selectView.style.display = 'flex';
    if (mindmapView) mindmapView.style.display = 'none';
  }
}

/* ─── Scan Filter State ─── */
let scanFilter = { main: 'ALL', modal: 'ALL' };

function setScanFilter(context, type) {
  scanFilter[context] = type;

  // Update active tab visual
  const prefix = context === 'main' ? 'main' : 'modal';
  ['All', 'Bluetooth', 'Network'].forEach(t => {
    const btn = document.getElementById(`${prefix}Tab${t}`);
    if (btn) btn.classList.toggle('active', t.toUpperCase() === type || (type === 'ALL' && t === 'All'));
  });

  // Re-render with new filter (no re-scan needed)
  if (context === 'main') renderMindmap();
  else renderModalMindmap();
}

function getFilteredDevices(context) {
  const filter = scanFilter[context] || 'ALL';
  if (filter === 'ALL') return scannedDevices;
  if (filter === 'BLUETOOTH') return scannedDevices.filter(d => d.conn && d.conn.toLowerCase().includes('bluetooth'));
  if (filter === 'NETWORK')   return scannedDevices.filter(d => d.conn && !d.conn.toLowerCase().includes('bluetooth'));
  return scannedDevices;
}

/* ─── Bluetooth & Network Scanner (Mindmap) ─── */
async function triggerDeviceScan() {
  const radar = document.getElementById('radarScanner');
  const svgCanvas = document.getElementById('mindmapCanvas');
  const scanBtn = document.getElementById('scanDevicesBtn');

  if (radar) radar.style.opacity = '1';
  if (svgCanvas) svgCanvas.style.opacity = '0.3';
  if (scanBtn) {
    scanBtn.disabled = true;
    scanBtn.innerHTML = '<i class="fa-solid fa-arrows-spin fa-spin"></i> Scanning Nearby...';
  }

  closeDeviceDetails();

  scannedDevices = await scanNearbyDevices();

  if (radar) radar.style.opacity = '0';
  if (svgCanvas) svgCanvas.style.opacity = '1';
  if (scanBtn) {
    scanBtn.disabled = false;
    scanBtn.innerHTML = '<i class="fa-solid fa-arrows-spin"></i> Scan Nearby Devices';
  }

  renderMindmap();
  const btCount  = scannedDevices.filter(d => d.conn && d.conn.toLowerCase().includes('bluetooth')).length;
  const netCount = scannedDevices.length - btCount;
  appendLog('SCANNER', `Discovery complete. Found ${scannedDevices.length} nodes (${btCount} Bluetooth, ${netCount} Network).`, 0, false);
}

/* ─── Transfer Strategy Change Handler (Create Form) ─── */
function handleTransferStrategyChange(strategy) {
  const localField = document.getElementById('localPathField');
  const p2pField = document.getElementById('p2pDeviceField');
  const sshPanel = document.getElementById('sshConfigPanel');

  if (strategy === 'NETWORK') {
    if (localField) localField.style.display = 'none';
    if (p2pField) p2pField.style.display = 'none';
    if (sshPanel) sshPanel.style.display = 'block';
  } else if (strategy === 'BLUETOOTH_P2P') {
    if (localField) localField.style.display = 'none';
    if (p2pField) p2pField.style.display = 'block';
    if (sshPanel) sshPanel.style.display = 'none';
    
    // Automatically open the device discovery modal
    openDeviceDiscoveryModal();
  } else {
    if (localField) localField.style.display = 'block';
    if (p2pField) p2pField.style.display = 'none';
    if (sshPanel) sshPanel.style.display = 'none';
  }
}

/* ─── Device Discovery Modal & Auto-fill ─── */
function openDeviceDiscoveryModal() {
  const modal = document.getElementById('deviceDiscoveryModal');
  if (modal) {
    modal.style.display = 'flex';
    // Reset pan/zoom state so it starts centered
    if (_mmState['modalMindmapCanvas']) {
      _mmState['modalMindmapCanvas'].tx = 0;
      _mmState['modalMindmapCanvas'].ty = 0;
      _mmState['modalMindmapCanvas'].scale = 1;
    }
    // Trigger fresh scan when opening
    triggerModalDeviceScan();
  }
}

function closeDeviceDiscoveryModal() {
  const modal = document.getElementById('deviceDiscoveryModal');
  if (modal) modal.style.display = 'none';
}

async function triggerModalDeviceScan() {
  const radar = document.getElementById('modalRadarScanner');
  const svg = document.getElementById('modalMindmapCanvas');
  if (radar) radar.style.opacity = '1';
  if (svg) svg.style.opacity = '0.3';

  scannedDevices = await scanNearbyDevices();

  if (radar) radar.style.opacity = '0';
  if (svg) svg.style.opacity = '1';
  renderModalMindmap();
}

function renderMindmap() {
  const svg = document.getElementById('mindmapCanvas');
  if (!svg) return;
  renderMindmapToSvg(svg);
}

function renderModalMindmap() {
  const svg = document.getElementById('modalMindmapCanvas');
  if (!svg) return;
  renderMindmapToSvg(svg);
}

// ─── Pan / Zoom state keyed by svg id ───
const _mmState = {};
function _getMmState(svgId) {
  if (!_mmState[svgId]) _mmState[svgId] = { tx: 0, ty: 0, scale: 1, dragging: false, startX: 0, startY: 0, startTx: 0, startTy: 0 };
  return _mmState[svgId];
}

function renderMindmapToSvg(svg) {
  const svgId = svg.id;
  const state = _getMmState(svgId);

  svg.innerHTML = '';

  const width = svg.clientWidth || 700;
  const height = svg.clientHeight || 500;
  const centerX = width / 2;
  const centerY = height / 2;

  // ─── Defs ───
  const defs = document.createElementNS('http://www.w3.org/2000/svg', 'defs');
  defs.innerHTML = `
    <linearGradient id="centerGrad${svgId}" x1="0%" y1="0%" x2="100%" y2="100%">
      <stop offset="0%" stop-color="#8b5cf6"/>
      <stop offset="100%" stop-color="#4c1d95"/>
    </linearGradient>
    <linearGradient id="activeGrad${svgId}" x1="0%" y1="0%" x2="100%" y2="100%">
      <stop offset="0%" stop-color="#10b981"/>
      <stop offset="100%" stop-color="#047857"/>
    </linearGradient>
    <linearGradient id="inactiveGrad${svgId}" x1="0%" y1="0%" x2="100%" y2="100%">
      <stop offset="0%" stop-color="#ef4444"/>
      <stop offset="100%" stop-color="#991b1b"/>
    </linearGradient>
  `;
  svg.appendChild(defs);

  // ─── Invisible drag capture rect ───
  const bgRect = document.createElementNS('http://www.w3.org/2000/svg', 'rect');
  bgRect.setAttribute('width', '100%');
  bgRect.setAttribute('height', '100%');
  bgRect.setAttribute('fill', 'transparent');
  bgRect.style.cursor = 'grab';
  svg.appendChild(bgRect);

  // ─── Root group that will be pan/zoomed ───
  const rootG = document.createElementNS('http://www.w3.org/2000/svg', 'g');
  rootG.id = `${svgId}_root`;
  rootG.setAttribute('transform', `translate(${state.tx}, ${state.ty}) scale(${state.scale})`);
  svg.appendChild(rootG);

  const applyTransform = () => {
    const rootG = document.getElementById(`${svgId}_root`);
    if (rootG) rootG.setAttribute('transform', `translate(${state.tx}, ${state.ty}) scale(${state.scale})`);
  };

  if (!state.listenersAttached) {
    state.listenersAttached = true;

    // ─── Pan (drag) ───
    svg.addEventListener('mousedown', (e) => {
      if (e.target.closest && e.target.closest('.mindmap-node')) return;
      state.dragging = true;
      state.startX = e.clientX;
      state.startY = e.clientY;
      state.startTx = state.tx;
      state.startTy = state.ty;
      bgRect.style.cursor = 'grabbing';
      e.preventDefault();
    });

    document.addEventListener('mousemove', (e) => {
      if (!state.dragging) return;
      state.tx = state.startTx + (e.clientX - state.startX);
      state.ty = state.startTy + (e.clientY - state.startY);
      applyTransform();
    });

    document.addEventListener('mouseup', () => {
      if (state.dragging) {
        state.dragging = false;
        bgRect.style.cursor = 'grab';
      }
    });

    // ─── Zoom (scroll wheel: adjusts distance scale / node spacing) ───
    svg.addEventListener('wheel', (e) => {
      e.preventDefault();
      const zoomFactor = e.deltaY < 0 ? 1.15 : 0.87;
      const newDistanceScale = Math.min(80, Math.max(6, (state.distanceScale || 18) * zoomFactor));
      state.distanceScale = newDistanceScale;
      renderMindmapToSvg(svg);
    }, { passive: false });
  }

  // ─── Layout: compute logical center in local space ───
  const localCX = centerX;
  const localCY = centerY;

  const baseScale = state.distanceScale || 18;  // px per meter — dynamic on scroll wheel
  const minRadius = 70;  // minimum ring radius

  const context = svgId === 'modalMindmapCanvas' ? 'modal' : 'main';
  const devicesToRender = getFilteredDevices(context);

  // ─── Draw edges first ───
  devicesToRender.forEach((device, index) => {
    const angle = (index * (2 * Math.PI) / devicesToRender.length) - (Math.PI / 4);
    const radius = minRadius + (device.distance * baseScale);
    const x = localCX + radius * Math.cos(angle);
    const y = localCY + radius * Math.sin(angle);
    device._x = x;
    device._y = y;

    const line = document.createElementNS('http://www.w3.org/2000/svg', 'line');
    line.setAttribute('x1', localCX);
    line.setAttribute('y1', localCY);
    line.setAttribute('x2', x);
    line.setAttribute('y2', y);
    line.setAttribute('stroke', device.active ? '#10b981' : '#ef4444');
    line.setAttribute('stroke-width', '1.5');
    line.setAttribute('stroke-dasharray', '6,4');
    line.setAttribute('class', `connector-line ${device.active ? 'active' : 'inactive'}`);
    rootG.appendChild(line);
  });


  // ─── Draw device nodes ───
  devicesToRender.forEach((device) => {
    const x = device._x;
    const y = device._y;

    const nodeG = document.createElementNS('http://www.w3.org/2000/svg', 'g');
    nodeG.setAttribute('class', 'mindmap-node');
    nodeG.setAttribute('transform', `translate(${x}, ${y})`);
    nodeG.style.cursor = 'pointer';

    const statusColor = device.active ? '#10b981' : '#ef4444';
    const statusSymbol = device.active ? '\u2713' : '\u2717';
    const statusFill = device.active ? `url(#activeGrad${svgId})` : `url(#inactiveGrad${svgId})`;

    const isBt = device.conn && device.conn.toLowerCase().includes('bluetooth');
    const connColor = isBt ? '#3b82f6' : '#8b5cf6';
    const connLabel = isBt ? 'BT' : 'NET';

    nodeG.innerHTML = `
      <g class="mindmap-node-inner">
        <circle cx="0" cy="0" r="24" fill="${statusFill}" stroke="#fff" stroke-width="2" />
        <!-- conn type badge (top-left) -->
        <circle cx="-16" cy="-14" r="9" fill="${connColor}" stroke="#fff" stroke-width="1.5" />
        <text x="-16" y="-11" text-anchor="middle" fill="#fff" font-size="6.5" font-weight="800">${connLabel}</text>
        <!-- name label -->
        <rect x="-50" y="28" width="100" height="16" rx="4" fill="rgba(15,23,42,0.85)" />
        <text x="0" y="39" text-anchor="middle" fill="#fff" font-size="8" font-weight="700">${device.name}</text>
        <!-- distance badge -->
        <rect x="-22" y="-36" width="44" height="13" rx="3" fill="#e2e8f0" stroke="#cbd5e1" stroke-width="1"/>
        <text x="0" y="-26" text-anchor="middle" fill="#475569" font-size="7.5" font-weight="700">${device.distance}m</text>
        <!-- status indicator -->
        <circle cx="14" cy="-14" r="7" fill="#fff" stroke="${statusColor}" stroke-width="1.5" />
        <text x="14" y="-11" text-anchor="middle" fill="${statusColor}" font-size="8" font-weight="900">${statusSymbol}</text>
      </g>
    `;

    const isModal = svgId === 'modalMindmapCanvas';

    nodeG.addEventListener('mouseenter', () => {
      // Clear any pending hide timeout for this tooltip
      const ttId = 'mmTooltip_' + svgId;
      if (window[ttId + '_timeout']) clearTimeout(window[ttId + '_timeout']);
      
      showMindmapTooltip(device, x, y, svgId, isModal);
    });
    nodeG.addEventListener('mouseleave', () => {
      const ttId = 'mmTooltip_' + svgId;
      window[ttId + '_timeout'] = setTimeout(() => {
        const tt = document.getElementById(ttId);
        if (tt && !tt.matches(':hover')) tt.style.display = 'none';
      }, 150);
    });


    nodeG.addEventListener('click', (e) => {
      if (Math.abs(e.clientX - state.startX) > 4 || Math.abs(e.clientY - state.startY) > 4) return;
      e.stopPropagation();
      if (isModal) {
        selectMindmapDeviceAndClose(device.id, device.ip);
      } else {
        showDeviceDetails(device);
      }
    });

    rootG.appendChild(nodeG);
  });

  // ─── Center Host PC node (drawn last = on top) ───
  const centerG = document.createElementNS('http://www.w3.org/2000/svg', 'g');
  centerG.setAttribute('class', 'mindmap-node center-node');
  centerG.setAttribute('transform', `translate(${localCX}, ${localCY})`);
  centerG.innerHTML = `
    <circle cx="0" cy="0" r="34" fill="url(#centerGrad${svgId})" stroke="var(--pro-color)" stroke-width="3" filter="drop-shadow(0 0 10px rgba(139,92,246,0.3))"/>
    <text x="0" y="-4" text-anchor="middle" fill="#fff" font-size="10" font-weight="800">HOST PC</text>
    <text x="0" y="10" text-anchor="middle" fill="#c084fc" font-size="8" font-weight="700">CENTRAL</text>
  `;
  rootG.appendChild(centerG);
}


// ─── Unified Mindmap Device Tooltip ───
function showMindmapTooltip(device, nodeX, nodeY, svgId, isModal) {
  const svgEl = document.getElementById(svgId);
  if (!svgEl) return;

  const ttId = 'mmTooltip_' + svgId;
  let tooltip = document.getElementById(ttId);
  if (!tooltip) {
    tooltip = document.createElement('div');
    tooltip.id = ttId;
    tooltip.className = 'mindmap-tooltip';
    // Keep tooltip visible when hovered itself
    tooltip.addEventListener('mouseenter', () => {
      if (window[ttId + '_timeout']) clearTimeout(window[ttId + '_timeout']);
    });
    tooltip.addEventListener('mouseleave', () => { 
      tooltip.style.display = 'none'; 
    });
    document.body.appendChild(tooltip);
  }

  const state = _getMmState(svgId);
  const svgRect = svgEl.getBoundingClientRect();
  const screenX = svgRect.left + state.tx + nodeX * state.scale;
  const screenY = svgRect.top  + state.ty + nodeY * state.scale;

  const connectAction = isModal
    ? `selectMindmapDeviceAndClose('${device.id}', '${device.ip}')`
    : `showDeviceDetails(scannedDevices.find(d=>d.id==='${device.id}')); document.getElementById('${ttId}').style.display='none';`;

  tooltip.innerHTML = `
    <div class="mtt-header">
      <i class="fa-solid ${device.icon}"></i>
      <span>${device.name}</span>
      <span class="mtt-status ${device.active ? 'active' : 'inactive'}">${device.status}</span>
    </div>
    <div class="mtt-row"><span>IP</span><strong>${device.ip}</strong></div>
    <div class="mtt-row"><span>Connection</span><strong>${device.conn}</strong></div>
    <div class="mtt-row"><span>Distance</span><strong>${device.distance} m</strong></div>
    <div class="mtt-row"><span>Signal</span><strong>${device.rssi} dBm</strong></div>
    <div class="mtt-row"><span>Latency</span><strong>${device.active ? device.latency + ' ms' : '-'}</strong></div>
    <div class="mtt-actions">
      <button class="mtt-btn-connect" onclick="${connectAction}"><i class="fa-solid fa-link"></i> Connect</button>
      <button class="mtt-btn-info" onclick="document.getElementById('${ttId}').style.display='none'"><i class="fa-solid fa-xmark"></i></button>
    </div>
  `;

  // Position tooltip — keep it within viewport
  const ttW = 240, ttH = 220;
  let left = screenX + 32;
  let top  = screenY - 60;
  if (left + ttW > window.innerWidth)  left = screenX - ttW - 10;
  if (top  + ttH > window.innerHeight) top  = window.innerHeight - ttH - 10;
  if (top < 10) top = 10;

  tooltip.style.left    = left + 'px';
  tooltip.style.top     = top  + 'px';
  tooltip.style.display = 'block';
}

function selectMindmapDeviceAndClose(deviceId, ip) {
  const device = scannedDevices.find(d => d.id === deviceId);
  if (!device) return;
  selectedDeviceNode = device;
  const sshHostInput = document.getElementById('sshHost');
  if (sshHostInput) sshHostInput.value = ip;
  const p2pInput = document.getElementById('targetP2pDeviceId');
  if (p2pInput) p2pInput.value = deviceId;
  appendLog('SCANNER', `Selected target device: ${device.name} (${ip} / ${deviceId})`, 0, false);
  closeDeviceDiscoveryModal();
}


function selectDeviceFromMindmap(device) {
  selectedDeviceNode = device;

  // Auto-fill SSH host input if on Create form
  const sshHostInput = document.getElementById('sshHost');
  if (sshHostInput) sshHostInput.value = device.ip;

  // Auto-fill BT P2P target device ID input if on Create form
  const p2pInput = document.getElementById('targetP2pDeviceId');
  if (p2pInput) p2pInput.value = device.id;

  showDeviceDetails(device);
  closeDeviceDiscoveryModal();

  appendLog('SCANNER', `Selected target device: ${device.name} (${device.ip} / ${device.id})`, 0, false);
}

function showDeviceDetails(device) {
  selectedDeviceNode = device;
  const card = document.getElementById('deviceDetailCard');
  if (!card) return;

  document.getElementById('detailDeviceName').innerText = device.name;

  const statusBadge = document.getElementById('detailDeviceStatus');
  statusBadge.innerText = device.status;
  statusBadge.className = `status-pill ${device.active ? 'success' : 'error'}`;

  const icon = document.getElementById('detailDeviceIcon');
  icon.innerHTML = `<i class="fa-solid ${device.icon}"></i>`;
  icon.style.background = device.active ? '#d1fae5' : '#fee2e2';
  icon.style.color = device.active ? '#047857' : '#b91c1c';

  document.getElementById('detailDeviceIp').innerText = device.ip;
  document.getElementById('detailDeviceConn').innerText = device.conn;
  document.getElementById('detailDeviceDistance').innerText = `${device.distance} meters`;
  document.getElementById('detailDeviceRssi').innerText = `${device.rssi} dBm`;
  document.getElementById('detailDeviceLatency').innerText = device.active ? `${device.latency} ms` : '-';

  card.style.display = 'block';
}

function closeDeviceDetails() {
  const card = document.getElementById('deviceDetailCard');
  if (card) card.style.display = 'none';
  selectedDeviceNode = null;
}

function useDeviceForTransfer() {
  if (!selectedDeviceNode) return;

  const targetInput = document.getElementById('targetDeviceId');
  if (targetInput) {
    targetInput.value = selectedDeviceNode.id;
  }

  const sshHostInput = document.getElementById('sshHost');
  if (sshHostInput) sshHostInput.value = selectedDeviceNode.ip;

  const p2pInput = document.getElementById('targetP2pDeviceId');
  if (p2pInput) p2pInput.value = selectedDeviceNode.id;

  appendLog('SYSTEM', `Selected device ${selectedDeviceNode.name} (${selectedDeviceNode.id}) as transfer destination.`, 0, false);
}

async function loadRecentPipelines() {
  const container = document.getElementById('recentsList');
  if (!container) return;

  const list = await fetchPipelines();
  if (!list || list.length === 0) {
    container.innerHTML = `<div style="color:var(--slate-500); padding:0.5rem 0.75rem; font-size:0.8rem;">No pipelines found</div>`;
    return;
  }

  container.innerHTML = list.map(p => {
    const isActive = p.id === currentPipelineId ? ' active' : '';
    return `
      <div class="recent-item${isActive}" onclick="selectRecentPipeline(${p.id})">
        <div class="recent-item-info">
          <i class="fa-solid fa-diagram-project"></i>
          <span>${escapeHtml(p.name)}</span>
        </div>
        <div class="recent-item-actions">
          <button onclick="editPipelineName(${p.id}, event)" title="Rename"><i class="fa-solid fa-pen-to-square"></i></button>
          <button onclick="deletePipeline(${p.id}, event)" title="Delete"><i class="fa-solid fa-trash-can"></i></button>
        </div>
      </div>
    `;
  }).join('');
}

function showDashboardOverview() {
  const overviewView = document.getElementById('dashboardOverviewView');
  const detailLayout = document.getElementById('dashboardDetailLayout');

  if (overviewView) overviewView.style.display = 'flex';
  if (detailLayout) detailLayout.style.display = 'none';

  renderDashboardProjectsOverview();
}

async function renderDashboardProjectsOverview() {
  const grid = document.getElementById('dashboardOverviewGrid');
  if (!grid) return;

  grid.innerHTML = '<div style="color:var(--slate-400); font-size:0.9rem; padding:1rem;"><i class="fa-solid fa-spinner fa-spin"></i> Loading recent projects...</div>';

  const pipelines = await fetchPipelines();

  if (!pipelines || pipelines.length === 0) {
    grid.innerHTML = `
      <div class="boring-empty-card">
        <div class="boring-emoji-ring">
          <i class="fa-solid fa-face-meh"></i>
        </div>
        <h3 class="boring-title">Boring...</h3>
        <p class="boring-desc">No pipelines created yet. Create a pipeline to start automated builds and live monitoring.</p>
        <button class="btn-api btn-api-accent btn-boring-cta" onclick="switchTab('create')">
          <i class="fa-solid fa-circle-plus"></i> Create Pipeline
        </button>
      </div>
    `;
    return;
  }

  grid.innerHTML = pipelines.map(p => `
    <div class="project-card" onclick="selectRecentPipeline(${p.id})">
      <div class="pc-top-bar">
        <span class="pc-id-badge">ID #${p.id}</span>
        <span class="pc-tool-badge">${escapeHtml(p.buildToolType || 'GRADLE')}</span>
      </div>
      <h3 class="pc-name">${escapeHtml(p.name)}</h3>
      <div class="pc-repo-url">
        <i class="fa-brands fa-github"></i> ${escapeHtml(p.repositoryUrl || 'No Repository URL')}
      </div>
      <div class="pc-meta-row">
        <div class="pc-meta-item"><i class="fa-solid fa-code-branch"></i> ${escapeHtml(p.branch || 'main')}</div>
        <div class="pc-meta-item"><i class="fa-solid fa-network-wired"></i> ${escapeHtml(p.transferStrategy || 'LOCAL')}</div>
      </div>
      <div class="pc-footer">
        <button class="btn-api btn-api-accent pc-open-btn" onclick="selectRecentPipeline(${p.id}); event.stopPropagation();">
          Open Dashboard <i class="fa-solid fa-arrow-right"></i>
        </button>
        <div class="pc-actions">
          <button class="btn-icon" onclick="editPipelineName(${p.id}, event)" title="Rename"><i class="fa-solid fa-pen-to-square"></i></button>
          <button class="btn-icon btn-icon-danger" onclick="deletePipeline(${p.id}, event)" title="Delete"><i class="fa-solid fa-trash-can"></i></button>
        </div>
      </div>
    </div>
  `).join('');
}

function selectRecentPipeline(id) {
  currentPipelineId = id;
  const idInput = document.getElementById('pipelineIdInput');
  if (idInput) {
    idInput.value = id;
  }
  
  if (typeof showCodeViewerIdleState === 'function') {
    showCodeViewerIdleState();
  }
  
  // Highlight active
  document.querySelectorAll('.recents-list .recent-item').forEach(el => el.classList.remove('active'));
  const items = document.querySelectorAll('.recents-list .recent-item');
  items.forEach(item => {
    if (item.getAttribute('onclick') && item.getAttribute('onclick').includes(`selectRecentPipeline(${id})`)) {
      item.classList.add('active');
    }
  });

  updateSubscribedTopicLabel();
  if (typeof stompClient !== 'undefined' && stompClient?.connected) {
    reSubscribeTopics();
  }

  // Switch to detail view
  const overviewView = document.getElementById('dashboardOverviewView');
  const detailLayout = document.getElementById('dashboardDetailLayout');
  if (overviewView) overviewView.style.display = 'none';
  if (detailLayout) detailLayout.style.display = 'flex';

  appendLog('SYSTEM', `Loaded pipeline ID: ${id}`, 0, false);
  switchTab('dashboard', true); // Skip overview reset when selecting a specific project
}

async function editPipelineName(id, event) {
  if (event) event.stopPropagation();
  const newName = prompt("Enter new name for the pipeline:");
  if (!newName || newName.trim() === '') return;

  const host = document.getElementById('wsHostInput')?.value.trim() || '';
  let errorMsg = null;
  try {
    const enc = encodeURIComponent(newName.trim());
    const resp = await fetch(`${host}/api/v1/pipelines/${id}?name=${enc}`, { method: 'PUT' });
    const body = await resp.json();
    if (!resp.ok || !body.success) {
      errorMsg = body?.message || `HTTP ${resp.status}`;
    }
  } catch (e) {
    errorMsg = 'Network error: ' + e.message;
  }

  if (!errorMsg) {
    appendLog('SYSTEM', `✓ Pipeline renamed to "${newName}"`, 0, false);
    showToastNotification(`Pipeline renamed to "${newName}"`, 'success', 'Rename Successful');
    loadRecentPipelines();
    renderDashboardProjectsOverview();
  } else {
    appendLog('SYSTEM', `✗ Failed to rename pipeline: ${errorMsg}`, 0, true);
    showCustomErrorModal('Rename Failed', errorMsg);
  }
}

async function deletePipeline(id, event) {
  if (event) event.stopPropagation();
  if (!confirm("Are you sure you want to delete this pipeline?")) return;

  const host = document.getElementById('wsHostInput')?.value.trim() || '';
  let errorMsg = null;
  try {
    const resp = await fetch(`${host}/api/v1/pipelines/${id}`, { method: 'DELETE' });
    const body = await resp.json();
    if (!resp.ok || !body.success) {
      errorMsg = body?.message || `HTTP ${resp.status}`;
    }
  } catch (e) {
    errorMsg = 'Network error: ' + e.message;
  }

  if (!errorMsg) {
    appendLog('SYSTEM', `✓ Pipeline ID: ${id} deleted.`, 0, false);
    if (currentPipelineId === id) {
      currentPipelineId = null;
      const idInput = document.getElementById('pipelineIdInput');
      if (idInput) idInput.value = '';
      updateSubscribedTopicLabel();
      // Return to overview since the active pipeline was deleted
      showDashboardOverview();
    }
    loadRecentPipelines();
    renderDashboardProjectsOverview();
  } else {
    appendLog('SYSTEM', `✗ Failed to delete pipeline: ${errorMsg}`, 0, true);
    showCustomErrorModal('Delete Failed', errorMsg);
  }
}

/* ─── Path Dropdown ─── */
/* ─── WebSocket Label ─── */
function updateSubscribedTopicLabel() {
  const el = document.getElementById('subscribedTopicLabel');
  if (el) el.innerText = `pipeline/${currentPipelineId}/*`;
}

/* ─── Node Timeline ─── */
function renderVerticalNodes() {
  const container = document.getElementById('nodesTimeline');
  if (!container) return;

  container.innerHTML = PIPELINE_STEPS.map((step, index) => {
    let state = 'PENDING';
    let iconClass = 'fa-solid fa-circle-dashed';

    if (index < currentStepIndex) {
      state = 'SUCCESS';
      iconClass = 'fa-solid fa-check';
    } else if (index === currentStepIndex) {
      state = 'IN_PROGRESS';
      iconClass = 'fa-solid fa-spinner fa-spin';
    }

    return `
      <div class="timeline-node ${state}" id="node-${step.id}">
        <div class="node-dot"><i class="fa-solid ${iconClass.replace('fa-solid ','')}"></i></div>
        <div class="node-info">
          <div class="node-name">${step.name}</div>
          <div class="node-desc">${step.desc}</div>
          <span class="node-state-chip">${state}</span>
        </div>
      </div>
    `;
  }).join('');

  updateTimelineProgress();
}

function applyStepStatusUpdate(dto) {
  if (dto?.pipelineId && Number(dto.pipelineId) !== Number(currentPipelineId)) return;

  const nodeEl = document.getElementById(`node-${dto.step}`);
  if (!nodeEl) return;

  nodeEl.className = `timeline-node ${dto.state}`;

  const chip = nodeEl.querySelector('.node-state-chip');
  if (chip) chip.innerText = dto.state;

  const icon = nodeEl.querySelector('.node-dot i');
  if (icon) {
    icon.className = 'fa-solid ';
    if      (dto.state === 'SUCCESS')    icon.className += 'fa-check';
    else if (dto.state === 'FAILED')     icon.className += 'fa-xmark';
    else if (dto.state === 'IN_PROGRESS' || dto.state === 'RUNNING')
                                         icon.className += 'fa-spinner fa-spin';
    else                                 icon.className += 'fa-circle-dashed';
  }

  if (dto.statusMessage) {
    const desc = nodeEl.querySelector('.node-desc');
    if (desc) desc.innerText = dto.statusMessage;
  }

  // Auto-complete previous steps to SUCCESS if this step is actively running or completed
  const stepIndex = PIPELINE_STEPS.findIndex(s => s.id === dto.step);
  if (stepIndex !== -1) {
    for (let i = 0; i < stepIndex; i++) {
      const prevStepId = PIPELINE_STEPS[i].id;
      const prevNodeEl = document.getElementById(`node-${prevStepId}`);
      if (prevNodeEl && !prevNodeEl.classList.contains('SUCCESS') && !prevNodeEl.classList.contains('FAILED')) {
        prevNodeEl.className = 'timeline-node SUCCESS';
        const prevChip = prevNodeEl.querySelector('.node-state-chip');
        if (prevChip) prevChip.innerText = 'SUCCESS';
        const prevIcon = prevNodeEl.querySelector('.node-dot i');
        if (prevIcon) prevIcon.className = 'fa-solid fa-check';
      }
    }
  }

  // Handle Run/Stop button styling based on pipeline status
  const runBtn = document.getElementById('btnRunPipeline');
  if (runBtn) {
    if (dto.step === 'FIND_BUILD' && (dto.state === 'IN_PROGRESS' || dto.state === 'RUNNING')) {
      isPipelineRunningGlobal = true;
      runBtn.className = 'btn-api btn-api-danger';
      runBtn.innerHTML = '<i class="fa-solid fa-stop"></i> Stop Pipeline';
      // Reset code viewer on FIND_BUILD start to clear any previous build state
      resetCodeViewer();
    } else if (dto.step === 'FETCH_SOURCE' && dto.state === 'IN_PROGRESS') {
      // Also reset on FETCH_SOURCE in case the first step was missed (e.g. Gradle cache hit)
      if (document.getElementById('dashboardStage')?.classList.contains('has-error')) {
        resetCodeViewer();
      }
    } else if (dto.state === 'FAILED' || (dto.step === 'RELOAD' && dto.state === 'SUCCESS')) {
      isPipelineRunningGlobal = false;
      runBtn.className = 'btn-api btn-api-accent';
      runBtn.innerHTML = '<i class="fa-solid fa-play"></i> Run Pipeline';
      if (dto.step === 'RELOAD' && dto.state === 'SUCCESS') {
        loadReadmeAndDisplay(dto.pipelineId || currentPipelineId);
      }
    }
  }

  if (dto.state === 'FAILED') {
    codeViewerLockedOnError = true;
    if (currentSourceRenderTimer) {
      clearInterval(currentSourceRenderTimer);
      currentSourceRenderTimer = null;
    }
  }

  updateTimelineProgress();
}

function updateTimelineProgress() {
  const container = document.getElementById('nodesTimeline');
  if (!container) return;

  let gauge = document.getElementById('timelineProgressGauge');
  if (!gauge) {
    gauge = document.createElement('div');
    gauge.id = 'timelineProgressGauge';
    gauge.className = 'timeline-progress-gauge';
    container.appendChild(gauge);
  }

  const nodes = Array.from(container.querySelectorAll('.timeline-node'));
  if (nodes.length === 0) {
    gauge.style.height = '0px';
    return;
  }

  let lastActiveIndex = -1;
  nodes.forEach((node, idx) => {
    if (node.classList.contains('SUCCESS') || node.classList.contains('IN_PROGRESS') || node.classList.contains('RUNNING') || node.classList.contains('FAILED')) {
      lastActiveIndex = idx;
    }
  });

  if (lastActiveIndex === -1) {
    gauge.style.height = '0px';
    return;
  }

  const firstDot = nodes[0].querySelector('.node-dot');
  const targetDot = nodes[lastActiveIndex].querySelector('.node-dot');

  if (firstDot && targetDot) {
    const firstTop = firstDot.offsetTop + (firstDot.offsetHeight / 2);
    const targetTop = targetDot.offsetTop + (targetDot.offsetHeight / 2);
    gauge.style.top = `${firstTop}px`;
    gauge.style.height = `${targetTop - firstTop}px`;
    
    const targetNode = nodes[lastActiveIndex];
    if (targetNode.classList.contains('FAILED')) {
      gauge.style.background = 'var(--red-500)';
    } else if (targetNode.classList.contains('SUCCESS')) {
      if (lastActiveIndex === nodes.length - 1) {
        gauge.style.background = 'var(--green-500)';
      } else {
        gauge.style.background = 'linear-gradient(to bottom, var(--green-500), var(--primary))';
      }
    } else {
      gauge.style.background = 'linear-gradient(to bottom, var(--green-500), var(--primary))';
    }
  }
}

/* ─── Connection Status ─── */
function updateConnectionStatus(state, text) {
  const badge = document.getElementById('statusBadge');
  if (badge) badge.className = `status-indicator ${state}`;
  const textEl = document.getElementById('statusText');
  if (textEl) textEl.innerText = text;
}

/* ─── Logging ─── */
function escapeHtml(text) {
  return String(text)
    .replace(/&/g, '&amp;')
    .replace(/</g, '&lt;')
    .replace(/>/g, '&gt;')
    .replace(/"/g, '&quot;');
}

function appendLog(className, message, lineNo, isError) {
  logLineCount++;
  const consoleEl = document.getElementById('terminalConsole');
  if (!consoleEl) return;

  const line = document.createElement('div');
  line.className = `log-line${isError ? ' error-log' : ''}`;
  line.innerHTML = `
    <span class="log-num">${logLineCount}</span>
    <span class="log-class">[${className}]</span>
    <span class="log-msg">${escapeHtml(message)}</span>
  `;
  consoleEl.appendChild(line);
  consoleEl.scrollTop = consoleEl.scrollHeight;

  const badge = document.getElementById('logCountBadge');
  if (badge) badge.innerText = `${logLineCount} lines`;
}

function clearLogs() {
  const consoleEl = document.getElementById('terminalConsole');
  if (consoleEl) consoleEl.innerHTML = '';
  logLineCount = 0;
  const badge = document.getElementById('logCountBadge');
  if (badge) badge.innerText = '0 lines';
}

function resetCodeViewer() {
  codeViewerLockedOnError = false;

  if (currentSourceRenderTimer) {
    clearInterval(currentSourceRenderTimer);
    currentSourceRenderTimer = null;
  }

  // Close error panel & reset stage class
  closeErrorPanel();

  const idle = document.getElementById('codeViewerIdle');
  if (idle) {
    idle.style.display = 'flex';
    const ring = idle.querySelector('.idle-icon-ring');
    if (ring) ring.innerHTML = '<i class="fa-solid fa-spinner fa-spin"></i>';
    const title = idle.querySelector('.idle-title');
    const sub = idle.querySelector('.idle-sub');
    if (title) title.innerText = 'Initializing Build...';
    if (sub) sub.innerText = 'Scanning workspace and preparing build environment';
  }

  const fnEl = document.getElementById('codeViewerFilename');
  if (fnEl) fnEl.innerText = 'Preparing build...';

  const langEl = document.getElementById('codeViewerLang');
  if (langEl) langEl.innerText = '';

  const idxEl = document.getElementById('codeViewerFileIndex');
  if (idxEl) idxEl.innerText = '';

  const lcEl = document.getElementById('codeViewerLineCount');
  if (lcEl) lcEl.innerText = '';

  const container = document.getElementById('codeLinesContainer');
  if (container) container.innerHTML = '';
}

function showCodeViewerIdleState() {
  const idle = document.getElementById('codeViewerIdle');
  if (idle) {
    idle.style.display = 'flex';
    const ring = idle.querySelector('.idle-icon-ring');
    if (ring) ring.innerHTML = '<i class="fa-solid fa-code"></i>';
    const title = idle.querySelector('.idle-title');
    const sub = idle.querySelector('.idle-sub');
    if (title) title.innerText = 'No Active Build';
    if (sub) sub.innerText = 'Select a pipeline and run it to monitor real-time execution steps.';
  }

  const fnEl = document.getElementById('codeViewerFilename');
  if (fnEl) fnEl.innerText = 'Waiting for build...';

  const langEl = document.getElementById('codeViewerLang');
  if (langEl) langEl.innerText = '';

  const idxEl = document.getElementById('codeViewerFileIndex');
  if (idxEl) idxEl.innerText = '';

  const lcEl = document.getElementById('codeViewerLineCount');
  if (lcEl) lcEl.innerText = '';

  const container = document.getElementById('codeLinesContainer');
  if (container) container.innerHTML = '';
}

async function loadReadmeAndDisplay(pipelineId) {
  const host = document.getElementById('wsHostInput')?.value.trim() || '';
  try {
    const res = await fetch(`${host}/api/v1/pipelines/${pipelineId}/readme`);
    const fnEl = document.getElementById('codeViewerFilename');
    const langEl = document.getElementById('codeViewerLang');
    const idxEl = document.getElementById('codeViewerFileIndex');
    const lcEl = document.getElementById('codeViewerLineCount');
    const container = document.getElementById('codeLinesContainer');
    const idle = document.getElementById('codeViewerIdle');

    if (idle) idle.style.display = 'none';

    if (res.ok) {
      const body = await res.json();
      if (body.success && body.data) {
        const readmeContent = body.data;
        if (fnEl) fnEl.innerText = 'README.md';
        if (langEl) langEl.innerText = 'markdown';
        if (idxEl) idxEl.innerText = '';
        
        const lines = readmeContent.split('\n');
        if (lcEl) lcEl.innerText = `${lines.length} lines`;

        if (container) {
          container.innerHTML = lines.map((lineText, idx) => {
            const lineNum = idx + 1;
            return `
              <div class="code-viewer-line">
                <span class="cvl-num">${lineNum}</span>
                <span class="cvl-content">${escapeHtml(lineText)}</span>
              </div>
            `;
          }).join('');
        }
        return;
      }
    }
    
    // README.md not found or error
    if (fnEl) fnEl.innerText = 'README.md';
    if (langEl) langEl.innerText = 'text';
    if (idxEl) idxEl.innerText = '';
    if (lcEl) lcEl.innerText = '0 lines';
    if (container) {
      container.innerHTML = `
        <div class="code-viewer-line" style="color: var(--slate-500); font-style: italic; padding: 1.5rem; line-height: 1.6;">
          No README.md found in this project. Please try adding a README.md file.
        </div>
      `;
    }
  } catch (e) {
    console.error("Failed to load README.md", e);
  }
}

/* ─── Live Code Viewer Stream ─── */
let currentSourceRenderTimer = null;
let codeViewerLockedOnError = false;

function renderSourceFile(dto) {
  if (!dto || !dto.lines) return;
  if (dto.pipelineId && Number(dto.pipelineId) !== Number(currentPipelineId)) return;
  if (codeViewerLockedOnError) return;

  const idle = document.getElementById('codeViewerIdle');
  if (idle) idle.style.display = 'none';

  const fnEl = document.getElementById('codeViewerFilename');
  if (fnEl) fnEl.innerText = dto.relativePath || dto.filename || 'SourceFile';

  const langEl = document.getElementById('codeViewerLang');
  if (langEl) langEl.innerText = dto.language || 'text';

  const idxEl = document.getElementById('codeViewerFileIndex');
  if (idxEl && dto.totalFiles > 0) {
    idxEl.innerText = `File ${dto.currentFileIndex} of ${dto.totalFiles}`;
  }

  const lcEl = document.getElementById('codeViewerLineCount');
  if (lcEl) lcEl.innerText = `${dto.lines.length} lines`;

  const container = document.getElementById('codeLinesContainer');
  if (!container) return;

  if (currentSourceRenderTimer) {
    clearInterval(currentSourceRenderTimer);
    currentSourceRenderTimer = null;
  }

  container.innerHTML = '';
  const bodyEl = document.getElementById('codeViewerBody');

  let lineIdx = 0;
  const totalLines = dto.lines.length;
  // Calculate speed so rendering finishes within ~400ms - 800ms
  const intervalMs = Math.max(10, Math.min(40, Math.floor(600 / Math.max(1, totalLines))));

  currentSourceRenderTimer = setInterval(() => {
    if (lineIdx >= totalLines) {
      clearInterval(currentSourceRenderTimer);
      currentSourceRenderTimer = null;
      return;
    }

    const lineText = dto.lines[lineIdx];
    const lineNum = lineIdx + 1;
    const lineEl = document.createElement('div');
    lineEl.className = 'code-viewer-line just-added';
    lineEl.innerHTML = `
      <span class="cvl-num">${lineNum}</span>
      <span class="cvl-content">${highlightSyntax(lineText, dto.language)}</span>
    `;
    container.appendChild(lineEl);
    lineIdx++;

    if (bodyEl) {
      bodyEl.scrollTop = bodyEl.scrollHeight;
    }
  }, intervalMs);
}

/* ─── IntelliJ / Darcula Syntax Highlighter ─── */
function highlightSyntax(lineText, lang) {
  if (!lineText && lineText !== '') return '';
  if (lineText.length === 0) return '&nbsp;';

  // 1. Comments (entire line)
  if (/^\s*(\/\/|\/\*|\*|#).*/.test(lineText)) {
    return `<span class="syn-comment">${escapeHtml(lineText)}</span>`;
  }

  // Preserve leading spaces for proper code indentation
  const indentMatch = lineText.match(/^(\s+)/);
  const leadingSpaces = indentMatch ? indentMatch[1] : '';
  const trimmedLine = indentMatch ? lineText.substring(indentMatch[1].length) : lineText;

  let html = escapeHtml(trimmedLine);

  // 2. Inline comments (e.g. `int a = 5; // comment`)
  let commentPart = '';
  const commentIdx = html.indexOf('//');
  if (commentIdx !== -1) {
    commentPart = `<span class="syn-comment">${html.substring(commentIdx)}</span>`;
    html = html.substring(0, commentIdx);
  }

  // 3. String literals ("..." or '...')
  const stringStore = [];
  html = html.replace(/(&quot;[\s\S]*?&quot;|&#39;[\s\S]*?&#39;|"[^"]*"|'[^']*')/g, (match) => {
    const placeholder = `___STR_${stringStore.length}___`;
    stringStore.push(`<span class="syn-string">${match}</span>`);
    return placeholder;
  });

  // 4. Annotations (@Override, @Service, @Component, etc.)
  // Store them in placeholders to prevent sub-highlighting of parts (e.g., class names or keywords)
  const annotationStore = [];
  html = html.replace(/(^|[^a-zA-Z0-9_-])(@[A-Za-z0-9_]+)/g, (match, prefix, anno) => {
    const placeholder = `___ANNO_${annotationStore.length}___`;
    annotationStore.push(`<span class="syn-annotation">${anno}</span>`);
    return prefix + placeholder;
  });

  // 5. Keywords across languages (ensuring it doesn't match inside html tags or placeholders)
  const keywordsRegex = /\b(public|private|protected|package|import|class|interface|enum|void|return|static|final|new|this|super|extends|implements|try|catch|finally|throw|throws|if|else|for|while|do|switch|case|break|continue|default|fun|val|var|def|fn|let|mut|struct|impl|use|pub|async|await|type|const|null|true|false|boolean|int|long|double|float|char|byte|short|auto|extern|register|inline|restrict|volatile|sizeof)\b(?![^<]*>)/g;
  html = html.replace(keywordsRegex, '<span class="syn-keyword">$1</span>');

  // 6. Capitalized Types / Classes
  html = html.replace(/\b([A-Z][A-Za-z0-9_]*)\b(?![^<]*>)/g, (match) => {
    return `<span class="syn-type">${match}</span>`;
  });

  // 7. Numbers
  html = html.replace(/\b(\d+(\.\d+)?)\b(?![^<]*>)/g, '<span class="syn-number">$1</span>');

  // Restore annotations
  annotationStore.forEach((annoHtml, i) => {
    html = html.replace(`___ANNO_${i}___`, annoHtml);
  });

  // Restore string literals
  stringStore.forEach((strHtml, i) => {
    html = html.replace(`___STR_${i}___`, strHtml);
  });

  return leadingSpaces + html + commentPart;
}

/* ─── Error Panel (Split View) ─── */
function renderErrorSplitView(dto) {
  if (dto?.pipelineId && Number(dto.pipelineId) !== Number(currentPipelineId)) return;

  codeViewerLockedOnError = true;
  if (currentSourceRenderTimer) {
    clearInterval(currentSourceRenderTimer);
    currentSourceRenderTimer = null;
  }

  const stage = document.getElementById('dashboardStage');

  const stepBadge = document.getElementById('splitViewStepBadge');
  if (stepBadge) stepBadge.innerText = dto.failedStep || 'FAILED';

  const classEl = document.getElementById('errorClassName');
  if (classEl) classEl.innerText = dto.failedClassName || 'Unknown.java';

  const lineEl = document.getElementById('errorLineNum');
  if (lineEl) lineEl.innerText = dto.errorLineNumber || '?';

  const proFlag = document.getElementById('isUltraProFlag');
  if (proFlag) proFlag.innerText = dto.isUltraProUser ? 'Ultra Pro Active' : 'Freemium Tier';

  const aiText = document.getElementById('aiPreviewText');
  if (aiText) aiText.innerText = dto.aiAnalysisPreview || 'No AI analysis available.';

  const logBox = document.getElementById('fullTerminalLogBox');
  if (logBox) logBox.innerText = dto.fullTerminalLog || 'No build logs available.';

  // Show failing file code inside the main Code Viewer Panel!
  if (dto.codeSnippet && dto.codeSnippet.length > 0) {
    const idle = document.getElementById('codeViewerIdle');
    if (idle) idle.style.display = 'none';

    const fnEl = document.getElementById('codeViewerFilename');
    if (fnEl) fnEl.innerText = dto.failedClassName || 'FailingSource';

    const langEl = document.getElementById('codeViewerLang');
    const langName = detectLanguageJs(dto.failedClassName || 'java');
    if (langEl) langEl.innerText = langName;

    const idxEl = document.getElementById('codeViewerFileIndex');
    if (idxEl) idxEl.innerText = 'Error Location File';

    const lcEl = document.getElementById('codeViewerLineCount');
    if (lcEl) lcEl.innerText = `${dto.codeSnippet.length} lines`;

    const container = document.getElementById('codeLinesContainer');
    if (container) {
      if (currentSourceRenderTimer) {
        clearInterval(currentSourceRenderTimer);
        currentSourceRenderTimer = null;
      }
      container.innerHTML = '';

      dto.codeSnippet.forEach((lineText, idx) => {
        const lineNum = idx + 1;
        const isErrorLine = lineNum === dto.errorLineNumber;
        const lineEl = document.createElement('div');
        lineEl.className = isErrorLine ? 'code-viewer-line target-error' : 'code-viewer-line';
        lineEl.innerHTML = `
          <span class="cvl-num">${lineNum}</span>
          <span class="cvl-content">${highlightSyntax(lineText, langName)}</span>
        `;
        container.appendChild(lineEl);
      });

      // Smooth scroll the target-error line to the center of code viewer body
      // Use requestAnimationFrame to ensure DOM is fully painted before measuring
      requestAnimationFrame(() => {
        setTimeout(() => {
          const targetLine = container.querySelector('.code-viewer-line.target-error');
          const bodyEl = document.getElementById('codeViewerBody');
          if (targetLine && bodyEl) {
            // offsetTop is relative to offsetParent — walk up to codeViewerBody
            let el = targetLine;
            let top = 0;
            while (el && el !== bodyEl) {
              top += el.offsetTop;
              el = el.offsetParent;
            }
            const centeredTop = top - (bodyEl.clientHeight / 2) + (targetLine.offsetHeight / 2);
            bodyEl.scrollTo({ top: Math.max(0, centeredTop), behavior: 'smooth' });
          }
        }, 80);
      });
    }
  }

  if (stage) stage.classList.add('has-error');
}

function detectLanguageJs(filename) {
  if (!filename) return 'text';
  const name = filename.toLowerCase();
  if (name.endsWith('.kt') || name.endsWith('.kts')) return 'kotlin';
  if (name.endsWith('.java')) return 'java';
  if (name.endsWith('.gradle')) return 'groovy';
  if (name.endsWith('.py')) return 'python';
  if (name.endsWith('.c') || name.endsWith('.h')) return 'c';
  if (name.endsWith('.rs')) return 'rust';
  return 'text';
}

function closeErrorPanel() {
  const stage = document.getElementById('dashboardStage');
  if (stage) stage.classList.remove('has-error');
}

function closeErrorAnalysis() {
  closeErrorPanel();
}

window.addEventListener('resize', () => {
  if (currentTier === 'Pro' && scannedDevices.length > 0) {
    renderMindmap();
  }
});

/* ─── Build Candidates Modal ─── */
function showBuildCandidatesModal(candidates, pipelineId) {
  const modal = document.getElementById('buildCandidatesModal');
  const list  = document.getElementById('candidatesList');
  if (!modal || !list) return;

  modal.dataset.pipelineId = pipelineId;

  list.innerHTML = candidates.map((c, i) => {
    const filename = c.includes('/') ? c.substring(c.lastIndexOf('/') + 1) : c;
    const dir      = c.includes('/') ? c.substring(0, c.lastIndexOf('/')) : '';
    return `
      <label class="candidate-item" for="cand-${i}">
        <input type="radio" id="cand-${i}" name="artifactCandidate" value="${c}" ${i === 0 ? 'checked' : ''}>
        <div class="candidate-info">
          <span class="candidate-filename">${filename}</span>
          ${dir ? `<span class="candidate-path">${dir}</span>` : ''}
        </div>
        <i class="fa-solid fa-box candidate-icon"></i>
      </label>
    `;
  }).join('');

  modal.style.display = 'flex';
  appendLog('BUILD', `${candidates.length} artifact candidate(s) found. Awaiting your selection.`, 0, false);
}

async function confirmArtifactSelection() {
  const modal    = document.getElementById('buildCandidatesModal');
  const selected = modal.querySelector('input[name="artifactCandidate"]:checked') || modal.querySelector('input[name="buildCandidate"]:checked');
  if (!selected) {
    showToastNotification('Please select an artifact candidate before confirming.', 'warning', 'Artifact Selection Required');
    return;
  }

  const pipelineId   = modal.dataset.pipelineId;
  const artifactName = selected.value;

  const confirmBtn = document.getElementById('confirmArtifactBtn');
  if (confirmBtn) { confirmBtn.disabled = true; confirmBtn.innerHTML = '<i class="fa-solid fa-spinner fa-spin"></i> Confirming…'; }

  const host = document.getElementById('wsHostInput')?.value.trim() || '';
  try {
    await fetch(`${host}/api/v1/pipelines/${pipelineId}/select-artifact?artifactName=${encodeURIComponent(artifactName)}`, { method: 'POST' });
    appendLog('BUILD', `Artifact selected: ${artifactName}`, 0, false);
  } catch (e) {
    appendLog('BUILD', `Selection failed: ${e.message}`, 0, true);
  }

  if (modal) modal.style.display = 'none';
  if (confirmBtn) { confirmBtn.disabled = false; confirmBtn.innerHTML = '<i class="fa-solid fa-check"></i> Confirm Selection'; }
}

function closeBuildCandidatesModal() {
  const modal = document.getElementById('buildCandidatesModal');
  if (modal) modal.style.display = 'none';
}
