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

/* ─── Tab Navigation ─── */
function switchTab(tabName) {
  document.querySelectorAll('.nav-btn').forEach(b => b.classList.remove('active'));
  document.querySelectorAll('.page').forEach(p => p.classList.remove('active'));

  const btn = document.getElementById('tab-' + tabName);
  const page = document.getElementById('page-' + tabName);
  if (btn)  btn.classList.add('active');
  if (page) page.classList.add('active');
}

/* ─── Path Dropdown ─── */
function handlePathDropdownChange(val) {
  const customRow = document.getElementById('customPathRow');
  if (customRow) customRow.style.display = (val === 'custom') ? 'flex' : 'none';
}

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
      iconClass = 'fa-solid fa-spinner fa-spin-pulse';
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
}

function applyStepStatusUpdate(dto) {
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
                                         icon.className += 'fa-spinner fa-spin-pulse';
    else                                 icon.className += 'fa-circle-dashed';
  }

  if (dto.statusMessage) {
    const desc = nodeEl.querySelector('.node-desc');
    if (desc) desc.innerText = dto.statusMessage;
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

/* ─── Error Split View ─── */
function renderErrorSplitView(dto) {
  const mainPanel   = document.getElementById('mainPanel');
  const errorSec    = document.getElementById('errorAnalysisSection');
  const splitGrid   = document.getElementById('splitViewGrid');

  // Fill data
  const stepBadge = document.getElementById('splitViewStepBadge');
  if (stepBadge) stepBadge.innerText = dto.failedStep || 'FAILED';

  const classEl = document.getElementById('errorClassName');
  if (classEl) classEl.innerText = dto.failedClassName || 'Unknown.java';

  const lineEl = document.getElementById('errorLineNum');
  if (lineEl) lineEl.innerText = dto.errorLineNumber || '?';

  const codeBox = document.getElementById('codeSnippetBox');
  if (codeBox && dto.codeSnippet && dto.codeSnippet.length > 0) {
    codeBox.innerHTML = dto.codeSnippet.map((snippetLine, idx) => {
      const lineNum = (dto.errorLineNumber - 1) + idx;
      const isErrLine = lineNum === dto.errorLineNumber;
      return `<div class="code-row${isErrLine ? ' target-error' : ''}">
        <span class="log-num">${lineNum}</span>
        <span>${escapeHtml(snippetLine)}</span>
      </div>`;
    }).join('');
  }

  const proFlag = document.getElementById('isUltraProFlag');
  if (proFlag) proFlag.innerText = dto.isUltraProUser ? 'Ultra Pro Active' : 'Freemium Tier';

  const aiText = document.getElementById('aiPreviewText');
  if (aiText) aiText.innerText = dto.aiAnalysisPreview || 'No analysis available.';

  const logBox = document.getElementById('fullTerminalLogBox');
  if (logBox) logBox.innerText = dto.fullTerminalLog || 'No stacktrace available.';

  // Animate: make panel side-by-side
  if (mainPanel) mainPanel.classList.add('has-error');
}

function closeErrorAnalysis() {
  const mainPanel = document.getElementById('mainPanel');
  if (mainPanel) mainPanel.classList.remove('has-error');
}

/* ─── Simulations ─── */
function simulateStepUpdate() {
  currentStepIndex = (currentStepIndex + 1) % PIPELINE_STEPS.length;
  renderVerticalNodes();
  appendLog('SIMULATOR', `Step → ${PIPELINE_STEPS[currentStepIndex].id}`, 0, false);
}

function simulateLogStream() {
  const samples = [
    { c: 'GradleBuildStrategy', m: 'Resolving dependencies for compileClasspath…' },
    { c: 'ProcessRunner',       m: 'Executing: ./gradlew build --no-daemon' },
    { c: 'LogParser',           m: 'Compiler Warning: Unchecked cast on Line 32' },
    { c: 'ArtifactService',     m: 'Compressing build output → artifact.zip' }
  ];
  const s = samples[Math.floor(Math.random() * samples.length)];
  appendLog(s.c, s.m, Math.floor(Math.random() * 100), false);
}

function simulateErrorSplitView() {
  const dto = {
    pipelineId:      currentPipelineId,
    failedStep:      'COMPILE',
    failedClassName: 'PipelineExecutionService.java',
    errorLineNumber: 42,
    codeSnippet: [
      '  public void executeStep(Step step) {',
      '      if (step == null) throw new IllegalArgumentException();',
      '      messagingTemplate.convertAndSend(dest, failedStatus); // NPE',
      '  }'
    ],
    fullTerminalLog: 'java.lang.NullPointerException: Cannot invoke convertAndSend because messagingTemplate is null\n  at PipelineExecutionService.handleBuildError(PipelineExecutionService.java:42)',
    isUltraProUser:  true,
    aiAnalysisPreview: 'Inject @Autowired SimpMessagingTemplate in the constructor, or annotate the field with @NonNull to catch this earlier at compile-time.'
  };

  // Update the failed node visually
  const failedNode = document.getElementById(`node-${dto.failedStep}`);
  if (failedNode) {
    failedNode.className = 'timeline-node FAILED';
    const chip = failedNode.querySelector('.node-state-chip');
    if (chip) chip.innerText = 'FAILED';
  }

  renderErrorSplitView(dto);
  appendLog('ERROR', `Build error at ${dto.failedClassName}:${dto.errorLineNumber}`, dto.errorLineNumber, true);
}
