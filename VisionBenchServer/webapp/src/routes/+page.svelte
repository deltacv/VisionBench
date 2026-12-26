<script lang="ts">
	import { onMount } from 'svelte';
	import type {
		CameraDeviceInfo,
		ConfigData,
		PipelineInfo,
		SourceItemInfo,
		Status,
		SuperAccessPromptInfo,
		TunableFieldInfo,
		WorkspaceActionInfo,
		WorkspaceData
	} from '../lib/types';
	import TopBar from '../lib/components/TopBar.svelte';
	import StreamViewport from '../lib/components/StreamViewport.svelte';
	import ProjectsModal from '../lib/components/ProjectsModal.svelte';
	import CodeEditorPanel from '../lib/components/CodeEditorPanel.svelte';
	import WorkspaceActionModal from '../lib/components/WorkspaceActionModal.svelte';
	import SuperAccessModal from '../lib/components/SuperAccessModal.svelte';

	let status = $state<Status | null>(null);
	let pipelines = $state<PipelineInfo[]>([]);
	let sources = $state<string[]>([]);
	let sourceItems = $state<SourceItemInfo[]>([]);
	let tunables = $state<TunableFieldInfo[]>([]);
	let wsConnected = $state(false);
	let buildOutput = $state<string | null>(null);
	let buildStatus = $state<string | null>(null);
	let streamNonce = $state(0);
	let activeTab = $state<'controls' | 'tuner' | 'build'>('controls');
	let pipelineFilter = $state('');
	let fpsHistory = $state<number[]>([]);
	let copiedStreamUrl = $state(false);
	let sliderBounds = $state<Record<string, { min: number; max: number }>>({});

	// Create Input Source modal state
	let showCreateSource = $state(false);
	let createSourceType = $state<'image' | 'video' | 'camera' | 'http'>('image');
	let sourceName = $state('');
	let filePath = $state('');
	let sourceWidth = $state(0);
	let sourceHeight = $state(0);
	let httpUrl = $state('');
	let selectOnCreate = $state(true);
	let uploadingFile = $state(false);
	let creatingSource = $state(false);
	let createSourceError = $state<string | null>(null);

	// Camera enumeration state
	let cameras = $state<CameraDeviceInfo[]>([]);
	let loadingCameras = $state(false);
	let selectedCameraDev = $state<number | null>(null);
	let selectedResolution = $state('');
	let selectedFps = $state<number>(30);
	let selectedPixelFormat = $state('MJPEG');
	let exactPortMatch = $state(false);

	// Settings modal state
	let showSettings = $state(false);
	let configData = $state<ConfigData | null>(null);
	let savingConfig = $state(false);
	let settingsError = $state<string | null>(null);

	// Unified Project modal state
	let workspace = $state<WorkspaceData | null>(null);
	let showProjectModal = $state(false);
	let mainView = $state<'stream' | 'split' | 'code'>('stream');
	let requestedEditorFile = $state<string | null>(null);
	let projectBusy = $state(false);
	let showPipelineNewMenu = $state(false);
	let activeWorkspaceAction = $state<WorkspaceActionInfo | null>(null);
	let activeActionEndpoint = $state('/api/workspace/action');
	let actionToast = $state<{ message: string; ok: boolean } | null>(null);
	let toastTimer: ReturnType<typeof setTimeout> | null = null;
	let pendingSuperAccessPrompts = $state<SuperAccessPromptInfo[]>([]);

	function showActionToast(message: string, ok = true) {
		if (toastTimer) clearTimeout(toastTimer);
		actionToast = { message, ok };
		toastTimer = setTimeout(() => {
			actionToast = null;
		}, 4500);
	}

	const groupedWorkspaceActions = $derived.by(() => {
		const groups: Record<string, WorkspaceActionInfo[]> = {};
		for (const act of workspace?.actions ?? []) {
			const owner = act.owner || 'Plugins';
			if (!groups[owner]) groups[owner] = [];
			groups[owner].push(act);
		}
		return Object.entries(groups);
	});

	const activeSourceItem = $derived(
		sourceItems.find((s) => s.name === status?.activeSource) ?? null
	);

	const selectedCamera = $derived(
		cameras.find((c) => c.dev === selectedCameraDev) ?? null
	);

	const cameraResolutions = $derived.by(() => {
		if (!selectedCamera) return [];
		const seen = new Set<string>();
		const out: string[] = [];
		for (const m of selectedCamera.modes) {
			const r = `${m.width}x${m.height}`;
			if (!seen.has(r)) {
				seen.add(r);
				out.push(r);
			}
		}
		return out;
	});

	const cameraFpsOptions = $derived.by(() => {
		if (!selectedCamera || !selectedResolution) return [];
		const [w, h] = selectedResolution.split('x').map(Number);
		const seen = new Set<number>();
		for (const m of selectedCamera.modes) {
			if (m.width === w && m.height === h) seen.add(m.fps);
		}
		return Array.from(seen).sort((a, b) => b - a);
	});

	const cameraPixelFormats = $derived.by(() => {
		if (!selectedCamera || !selectedResolution) return [];
		const [w, h] = selectedResolution.split('x').map(Number);
		const seen = new Set<string>();
		for (const m of selectedCamera.modes) {
			if (m.width === w && m.height === h && m.fps === selectedFps) {
				seen.add(m.pixelFormat);
			}
		}
		return Array.from(seen);
	});

	const streamUrl = $derived.by(() => {
		if (!status) return '';
		const host = typeof window !== 'undefined' ? window.location.hostname : 'localhost';
		return `http://${host}:${status.mjpegPort}/stream.mjpg?t=${streamNonce}`;
	});

	const filteredPipelines = $derived.by(() => {
		const q = pipelineFilter.trim().toLowerCase();
		if (!q) return pipelines;
		return pipelines.filter(
			(p) => p.name.toLowerCase().includes(q) || p.source.toLowerCase().includes(q)
		);
	});

	const fpsSparklinePoints = $derived.by(() => {
		if (fpsHistory.length < 2) return '';
		const maxFps = Math.max(30, ...fpsHistory);
		const w = 120;
		const h = 24;
		return fpsHistory
			.map((v, i) => {
				const x = (i / (fpsHistory.length - 1)) * w;
				const y = h - Math.min(1, v / maxFps) * (h - 4) - 2;
				return `${x.toFixed(1)},${y.toFixed(1)}`;
			})
			.join(' ');
	});

	function pushFpsSample(fps: number) {
		fpsHistory = [...fpsHistory.slice(-29), fps];
	}

	function isNumericType(field: TunableFieldInfo): boolean {
		return (
			field.allowMode === 'ONLY_NUMBERS' ||
			field.allowMode === 'ONLY_NUMBERS_DECIMAL' ||
			['int', 'Integer', 'double', 'Double', 'float', 'Float', 'long', 'Long', 'Scalar'].includes(
				field.type
			)
		);
	}

	function isDecimalType(field: TunableFieldInfo): boolean {
		return (
			field.allowMode === 'ONLY_NUMBERS_DECIMAL' ||
			['double', 'Double', 'float', 'Float', 'Scalar'].includes(field.type)
		);
	}

	function getBounds(fieldName: string, currentVal: number) {
		const existing = sliderBounds[fieldName];
		if (existing) return existing;
		const max = currentVal > 255 ? Math.ceil(currentVal * 1.5) : 255;
		const min = currentVal < 0 ? Math.floor(currentVal * 1.5) : 0;
		return { min, max };
	}

	function setBounds(fieldName: string, min: number, max: number) {
		sliderBounds = { ...sliderBounds, [fieldName]: { min, max } };
	}

	async function fetchAll() {
		const [statusRes, pipesRes, sourcesRes, tunablesRes, workspaceRes] = await Promise.all([
			fetch('/api/status'),
			fetch('/api/pipelines'),
			fetch('/api/sources'),
			fetch('/api/tunables'),
			fetch('/api/workspace')
		]);
		if (statusRes.ok) {
			const s: Status = await statusRes.json();
			status = s;
			pushFpsSample(s.fps);
		}
		if (pipesRes.ok) {
			const data = await pipesRes.json();
			pipelines = data.pipelines ?? [];
		}
		if (sourcesRes.ok) {
			const data = await sourcesRes.json();
			sources = data.sources ?? [];
			sourceItems = data.items ?? [];
		}
		if (tunablesRes.ok) {
			tunables = await tunablesRes.json();
		}
		if (workspaceRes.ok) {
			workspace = await workspaceRes.json();
		}
	}

	function connectWebSocket() {
		const proto = window.location.protocol === 'https:' ? 'wss:' : 'ws:';
		const ws = new WebSocket(`${proto}//${window.location.host}/ws`);

		ws.onopen = () => {
			wsConnected = true;
		};

		ws.onmessage = (ev) => {
			const msg = JSON.parse(ev.data);
			switch (msg.type) {
				case 'snapshot':
					status = msg.status;
					if (msg.status) pushFpsSample(msg.status.fps);
					tunables = msg.tunables ?? [];
					if (msg.workspace) {
						workspace = msg.workspace;
					}
					if (msg.superAccessPending) {
						pollSuperAccessDaemon();
					}
					break;
				case 'status':
					status = msg.data;
					if (msg.data) pushFpsSample(msg.data.fps);
					break;
				case 'pipelineChange':
					if (status) {
						status = {
							...status,
							activePipelineIndex: msg.data.index,
							activePipeline: msg.data.name
						};
					}
					break;
				case 'pipelineListRefresh':
					fetch('/api/pipelines')
						.then((r) => r.json())
						.then((d) => (pipelines = d.pipelines ?? []));
					break;
				case 'sourcesUpdated':
					sources = msg.data.sources ?? [];
					sourceItems = msg.data.items ?? [];
					break;
				case 'configUpdated':
					configData = msg.data ?? null;
					break;
				case 'workspaceUpdated':
					workspace = msg.data ?? null;
					break;
				case 'superAccessCheckPending':
					pollSuperAccessDaemon();
					break;
				case 'tunablesUpdated':
					tunables = msg.data.fields ?? [];
					break;
				case 'buildStart':
					if (status) status = { ...status, buildRunning: true };
					buildStatus = 'BUILDING';
					break;
				case 'buildEnd':
					if (status) status = { ...status, buildRunning: false };
					buildStatus = msg.data.status ?? null;
					buildOutput = msg.data.output ?? null;
					if (buildStatus === 'FAILED') activeTab = 'build';
					break;
			}
		};

		ws.onclose = () => {
			wsConnected = false;
			setTimeout(connectWebSocket, 1500);
		};
	}

	async function selectPipeline(index: number) {
		await fetch('/api/pipelines/select', {
			method: 'POST',
			headers: { 'Content-Type': 'application/json' },
			body: JSON.stringify({ index })
		});
	}

	async function selectSource(name: string) {
		await fetch('/api/sources/select', {
			method: 'POST',
			headers: { 'Content-Type': 'application/json' },
			body: JSON.stringify({ name })
		});
	}

	async function deleteSource(name: string) {
		await fetch(`/api/sources/${encodeURIComponent(name)}`, {
			method: 'DELETE'
		});
	}

	async function openSettingsModal() {
		showSettings = true;
		settingsError = null;
		const res = await fetch('/api/config');
		if (res.ok) {
			configData = await res.json();
		} else {
			settingsError = 'Failed to load configuration';
		}
	}

	async function saveSettings(ev: SubmitEvent) {
		ev.preventDefault();
		if (!configData) return;
		savingConfig = true;
		settingsError = null;
		try {
			const res = await fetch('/api/config', {
				method: 'PATCH',
				headers: { 'Content-Type': 'application/json' },
				body: JSON.stringify({
					pauseOnImages: configData.pauseOnImages,
					webcamOpenTimeoutSec: configData.webcamOpenTimeoutSec,
					webcamNewFrameTimeoutSec: configData.webcamNewFrameTimeoutSec,
					pipelineTimeout: configData.pipelineTimeout,
					pipelineMaxFps: configData.pipelineMaxFps,
					videoRecordingSize: configData.videoRecordingSize,
					videoRecordingFps: configData.videoRecordingFps,
					autoAcceptSuperAccessOnTrusted: configData.autoAcceptSuperAccessOnTrusted
				})
			});
			if (!res.ok) {
				settingsError = 'Failed to save configuration';
				return;
			}
			showSettings = false;
		} catch (err) {
			settingsError = String(err);
		} finally {
			savingConfig = false;
		}
	}

	function openCreateSourceModal() {
		showCreateSource = true;
		createSourceError = null;
		sourceName = '';
		filePath = '';
		httpUrl = '';
		sourceWidth = 0;
		sourceHeight = 0;
		if (createSourceType === 'camera' && cameras.length === 0) {
			refreshCameras();
		}
	}

	async function refreshCameras() {
		loadingCameras = true;
		try {
			const res = await fetch('/api/cameras');
			if (res.ok) {
				const data = await res.json();
				cameras = data.cameras ?? [];
				if (cameras.length > 0) {
					selectCameraDevice(cameras[0].dev);
				} else {
					selectedCameraDev = null;
				}
			}
		} finally {
			loadingCameras = false;
		}
	}

	function selectCameraDevice(dev: number) {
		selectedCameraDev = dev;
		const cam = cameras.find((c) => c.dev === dev);
		if (!cam) return;
		if (!sourceName.trim()) {
			sourceName = cam.suggestedName;
		}
		if (cam.modes.length > 0) {
			const m = cam.modes[0];
			selectedResolution = `${m.width}x${m.height}`;
			selectedFps = m.fps;
			selectedPixelFormat = m.pixelFormat;
		}
	}

	async function handleFileUpload(ev: Event) {
		const input = ev.currentTarget as HTMLInputElement;
		const file = input.files?.[0];
		if (!file) return;
		uploadingFile = true;
		createSourceError = null;
		try {
			const form = new FormData();
			form.append('file', file);
			const res = await fetch('/api/sources/upload', { method: 'POST', body: form });
			const data = await res.json();
			if (!res.ok) {
				createSourceError = data.error ?? 'Failed to upload file';
				return;
			}
			filePath = data.path;
			if (!sourceName.trim() && data.suggestedName) {
				sourceName = data.suggestedName;
			}
		} catch (err) {
			createSourceError = String(err);
		} finally {
			uploadingFile = false;
		}
	}

	async function submitCreateSource(ev: SubmitEvent) {
		ev.preventDefault();
		creatingSource = true;
		createSourceError = null;
		try {
			let payload: Record<string, unknown> = {
				type: createSourceType,
				name: sourceName.trim(),
				select: selectOnCreate
			};

			if (createSourceType === 'image' || createSourceType === 'video') {
				payload.path = filePath.trim();
				payload.width = sourceWidth;
				payload.height = sourceHeight;
			} else if (createSourceType === 'http') {
				payload.url = httpUrl.trim();
			} else if (createSourceType === 'camera') {
				if (selectedCameraDev === null) {
					createSourceError = 'No camera selected';
					return;
				}
				const [w, h] = selectedResolution.split('x').map(Number);
				payload.dev = selectedCameraDev;
				payload.exactPortMatch = exactPortMatch;
				payload.width = w || 640;
				payload.height = h || 480;
				payload.fps = selectedFps;
				payload.pixelFormat = selectedPixelFormat;
			}

			const res = await fetch('/api/sources', {
				method: 'POST',
				headers: { 'Content-Type': 'application/json' },
				body: JSON.stringify(payload)
			});
			const data = await res.json();
			if (!res.ok) {
				createSourceError = data.error ?? 'Failed to create input source';
				return;
			}
			showCreateSource = false;
		} catch (err) {
			createSourceError = String(err);
		} finally {
			creatingSource = false;
		}
	}

	async function togglePause() {
		if (!status) return;
		const endpoint = status.paused ? '/api/pipelines/resume' : '/api/pipelines/pause';
		await fetch(endpoint, { method: 'POST' });
	}

	async function toggleOverlay() {
		if (!status) return;
		await fetch('/api/stream/overlay', {
			method: 'POST',
			headers: { 'Content-Type': 'application/json' },
			body: JSON.stringify({ enabled: !status.overlay })
		});
	}

	async function triggerBuild() {
		await fetch('/api/workspace/build', { method: 'POST' });
	}

	async function openProjectModal() {
		showProjectModal = true;
		const res = await fetch('/api/workspace');
		if (res.ok) {
			workspace = await res.json();
		}
	}

	async function toggleJavaCompilation() {
		if (!workspace) return;
		projectBusy = true;
		try {
			const res = await fetch('/api/workspace/java-compilation', {
				method: 'POST',
				headers: { 'Content-Type': 'application/json' },
				body: JSON.stringify({ enabled: !workspace.javaCompilationEnabled })
			});
			const data = await res.json().catch(() => ({}));
			if (res.ok && data.workspace) {
				workspace = data.workspace;
			}
		} finally {
			projectBusy = false;
		}
	}

	async function pollSuperAccessDaemon() {
		try {
			const res = await fetch('/api/superaccess/pending');
			if (res.ok) {
				pendingSuperAccessPrompts = await res.json();
			}
		} catch {
			// Ignore transient errors
		}
	}

	async function respondToSuperAccess(id: number, granted: boolean) {
		const res = await fetch('/api/superaccess/respond', {
			method: 'POST',
			headers: { 'Content-Type': 'application/json' },
			body: JSON.stringify({ id, granted })
		});
		if (res.ok) {
			pendingSuperAccessPrompts = pendingSuperAccessPrompts.filter((p) => p.id !== id);
		}
	}

	function handleActionOpenUrl(openUrl?: string | null) {
		if (openUrl) {
			window.open(openUrl, '_blank', 'noopener');
		}
	}

	async function triggerWorkspaceAction(act: WorkspaceActionInfo) {
		showPipelineNewMenu = false;
		if ((act.fields?.length ?? 0) > 0 || Boolean(act.confirmMessage)) {
			activeActionEndpoint = '/api/workspace/action';
			activeWorkspaceAction = act;
			return;
		}
		const res = await fetch('/api/workspace/action', {
			method: 'POST',
			headers: { 'Content-Type': 'application/json' },
			body: JSON.stringify({ id: act.id })
		});
		const data = await res.json().catch(() => ({}));
		if (!res.ok) {
			showActionToast(data.error ?? 'Action failed', false);
		} else {
			if (data.message) showActionToast(data.message, true);
			handleActionOpenUrl(data.openUrl);
		}
	}

	async function triggerPipelineAction(p: PipelineInfo) {
		const act = p.action;
		if (!act) return;
		if ((act.fields?.length ?? 0) > 0 || Boolean(act.confirmMessage)) {
			activeActionEndpoint = '/api/pipelines/action';
			activeWorkspaceAction = {
				id: String(p.index),
				title: `${act.label} — ${p.name}`,
				description: act.tooltip ?? '',
				owner: p.source,
				submitLabel: act.submitLabel ?? act.label,
				confirmMessage: act.confirmMessage ?? null,
				destructive: Boolean(act.destructive),
				fields: act.fields ?? []
			};
			return;
		}
		const res = await fetch('/api/pipelines/action', {
			method: 'POST',
			headers: { 'Content-Type': 'application/json' },
			body: JSON.stringify({ id: String(p.index), inputs: {} })
		});
		const data = await res.json().catch(() => ({}));
		if (!res.ok) {
			showActionToast(data.error ?? 'Pipeline action failed', false);
		} else {
			if (data.message) showActionToast(data.message, true);
			handleActionOpenUrl(data.openUrl);
		}
	}

	async function updateTunable(name: string, index: number, value: string) {
		tunables = tunables.map((f) =>
			f.name === name
				? {
						...f,
						values: f.values.map((v) => (v.index === index ? { ...v, value } : v))
					}
				: f
		);

		await fetch(`/api/tunables/${encodeURIComponent(name)}`, {
			method: 'PATCH',
			headers: { 'Content-Type': 'application/json' },
			body: JSON.stringify({ index, value })
		});
	}

	async function copyStreamUrl() {
		if (!streamUrl) return;
		await navigator.clipboard.writeText(streamUrl.split('?')[0]);
		copiedStreamUrl = true;
		setTimeout(() => (copiedStreamUrl = false), 1500);
	}

	onMount(() => {
		fetchAll();
		connectWebSocket();
	});
</script>

<div class="min-h-screen lg:h-screen lg:overflow-hidden bg-zinc-950 text-zinc-100 flex flex-col selection:bg-sky-500/30">
	<TopBar
		{status}
		{workspace}
		{wsConnected}
		{fpsSparklinePoints}
		{mainView}
		onChangeView={(v) => (mainView = v)}
		onOpenProjects={openProjectModal}
		onOpenSettings={openSettingsModal}
	/>

	<!-- Main Workspace -->
	<main class="flex-1 min-h-0 grid grid-cols-1 lg:grid-cols-12 gap-4 p-4 max-w-[1800px] w-full mx-auto">
		<div class="lg:col-span-8 min-h-0 flex flex-col">
			{#if mainView === 'stream'}
				<StreamViewport
					{status}
					{streamUrl}
					{copiedStreamUrl}
					onToggleOverlay={toggleOverlay}
					onCopyUrl={copyStreamUrl}
					onReload={() => (streamNonce += 1)}
					onTogglePause={togglePause}
				/>
			{/if}

			<div class="{mainView === 'stream' ? 'hidden' : 'flex flex-col flex-1 min-h-0'}">
				<CodeEditorPanel
					workspaceName={workspace?.name ?? 'Scratchpad'}
					requestedFile={requestedEditorFile}
					onRequestedFileHandled={() => (requestedEditorFile = null)}
					onTriggerBuild={triggerBuild}
				/>
			</div>
		</div>

		<!-- Right Column (Compact Stream in Split + Tabbed Sidebar) -->
		<div class="lg:col-span-4 flex flex-col gap-4 min-h-0">
			{#if mainView === 'split'}
				<div class="h-[260px] shrink-0 flex flex-col min-h-0">
					<StreamViewport
						{status}
						{streamUrl}
						{copiedStreamUrl}
						onToggleOverlay={toggleOverlay}
						onCopyUrl={copyStreamUrl}
						onReload={() => (streamNonce += 1)}
						onTogglePause={togglePause}
					/>
				</div>
			{/if}

			<aside class="flex-1 flex flex-col rounded-xl border border-zinc-800 bg-zinc-900 overflow-hidden shadow-lg min-h-0">
			<!-- Tabs -->
			<nav class="grid grid-cols-3 border-b border-zinc-800 bg-zinc-950/60 text-xs font-medium">
				<button
					onclick={() => (activeTab = 'controls')}
					class="py-2.5 text-center transition cursor-pointer border-b-2 {activeTab === 'controls'
						? 'border-sky-500 text-sky-400 bg-zinc-900'
						: 'border-transparent text-zinc-400 hover:text-zinc-200'}"
				>
					Pipeline
				</button>
				<button
					onclick={() => (activeTab = 'tuner')}
					class="py-2.5 text-center transition cursor-pointer border-b-2 {activeTab === 'tuner'
						? 'border-sky-500 text-sky-400 bg-zinc-900'
						: 'border-transparent text-zinc-400 hover:text-zinc-200'}"
				>
					Tuner ({tunables.length})
				</button>
				<button
					onclick={() => (activeTab = 'build')}
					class="py-2.5 text-center transition cursor-pointer border-b-2 flex items-center justify-center gap-1.5 {activeTab ===
					'build'
						? 'border-sky-500 text-sky-400 bg-zinc-900'
						: 'border-transparent text-zinc-400 hover:text-zinc-200'}"
				>
					<span>Build</span>
					{#if status?.buildRunning}
						<span class="h-2 w-2 rounded-full bg-sky-400 animate-ping"></span>
					{:else if buildStatus === 'FAILED'}
						<span class="h-2 w-2 rounded-full bg-rose-500"></span>
					{:else if buildStatus === 'SUCCESS'}
						<span class="h-2 w-2 rounded-full bg-emerald-500"></span>
					{/if}
				</button>
			</nav>

			<!-- Tab Content -->
			<div class="flex-1 p-4 overflow-y-auto max-h-[78vh] flex flex-col gap-4">
				{#if activeTab === 'controls'}
					<!-- Input Source -->
					<div class="flex flex-col gap-1.5">
						<div class="flex items-center justify-between">
							<label for="source-select" class="text-xs font-medium uppercase tracking-wider text-zinc-400">
								Input Source
							</label>
							<div class="flex items-center gap-1.5">
								{#if activeSourceItem && !activeSourceItem.isDefault}
									<button
										type="button"
										onclick={() => deleteSource(activeSourceItem.name)}
										title="Delete selected source"
										class="rounded border border-rose-800/70 bg-rose-950/60 px-2 py-0.5 text-[11px] font-medium text-rose-300 hover:bg-rose-900/70 transition cursor-pointer"
									>
										Delete
									</button>
								{/if}
								<button
									type="button"
									onclick={openCreateSourceModal}
									class="rounded border border-sky-700/70 bg-sky-950/60 px-2 py-0.5 text-[11px] font-medium text-sky-300 hover:bg-sky-900/70 transition cursor-pointer"
								>
									+ New Source
								</button>
							</div>
						</div>
						<select
							id="source-select"
							value={status?.activeSource ?? ''}
							onchange={(e) => selectSource(e.currentTarget.value)}
							class="rounded-lg border border-zinc-700 bg-zinc-950 px-3 py-2 text-sm text-zinc-100 focus:border-sky-500 focus:outline-none"
						>
							{#each sources as src}
								<option value={src} selected={src === status?.activeSource}>{src}</option>
							{/each}
						</select>
					</div>

					<!-- Pipeline Search + List -->
					<div class="flex flex-col gap-2 flex-1 min-h-0">
						<div class="flex items-center justify-between relative">
							<span class="text-xs font-medium uppercase tracking-wider text-zinc-400">
								Pipelines ({pipelines.length})
							</span>
							{#if groupedWorkspaceActions.length > 0}
								<div class="relative">
									<button
										type="button"
										onclick={() => (showPipelineNewMenu = !showPipelineNewMenu)}
										class="rounded border border-sky-700/70 bg-sky-950/60 px-2 py-0.5 text-[11px] font-medium text-sky-300 hover:bg-sky-900/70 transition cursor-pointer"
									>
										+ New
									</button>

									{#if showPipelineNewMenu}
										<button
											type="button"
											aria-label="Close menu"
											onclick={() => (showPipelineNewMenu = false)}
											class="fixed inset-0 z-30 cursor-default"
										></button>
										<div
											class="absolute right-0 mt-1.5 w-64 rounded-lg border border-zinc-700 bg-zinc-900 shadow-xl z-40 py-1.5 divide-y divide-zinc-800"
										>
											{#each groupedWorkspaceActions as [owner, actions] (owner)}
												<div class="py-1">
													<div class="px-3 py-1 text-[10px] font-semibold uppercase tracking-wider text-zinc-500">
														{owner}
													</div>
													{#each actions as act (act.id)}
														<button
															type="button"
															onclick={() => triggerWorkspaceAction(act)}
															class="w-full text-left px-3 py-1.5 text-xs text-zinc-200 hover:bg-sky-500/15 hover:text-sky-200 transition cursor-pointer"
														>
															{act.title}
														</button>
													{/each}
												</div>
											{/each}
										</div>
									{/if}
								</div>
							{/if}
						</div>

						<input
							type="text"
							bind:value={pipelineFilter}
							placeholder="Filter pipelines..."
							class="rounded-lg border border-zinc-700 bg-zinc-950 px-3 py-1.5 text-xs text-zinc-100 placeholder:text-zinc-500 focus:border-sky-500 focus:outline-none"
						/>

						<div class="flex flex-col gap-1.5 overflow-y-auto max-h-[46vh] pr-1">
							{#each filteredPipelines as p}
								{@const isActive = p.index === status?.activePipelineIndex}
								<div
									class="w-full rounded-lg border transition flex items-center justify-between gap-2 px-3 py-2 {isActive
										? 'border-sky-500 bg-sky-500/15 text-white'
										: 'border-zinc-800 bg-zinc-950/70 text-zinc-300 hover:border-zinc-700 hover:bg-zinc-800/70'}"
								>
									<button
										type="button"
										onclick={() => selectPipeline(p.index)}
										class="flex-1 min-w-0 text-left cursor-pointer flex items-center justify-between gap-2"
									>
										<span class="text-sm font-medium truncate">{p.name}</span>
										<span
											class="shrink-0 rounded px-1.5 py-0.5 text-[10px] font-mono {p.source === 'CLASSPATH'
												? 'bg-zinc-800 text-zinc-400'
												: p.source === 'PLUGIN'
													? 'bg-sky-500/20 text-sky-300'
													: 'bg-indigo-500/20 text-indigo-300'}"
										>
											{p.source === 'CLASSPATH' ? 'CORE' : p.source === 'PLUGIN' ? 'PLUGIN' : 'JAVA'}
										</span>
									</button>
									{#if p.action}
										<button
											type="button"
											title={p.action.tooltip ?? p.action.label}
											onclick={() => triggerPipelineAction(p)}
											class="shrink-0 rounded-md border px-2 py-1 text-[11px] font-medium transition cursor-pointer {p.action.destructive
												? 'border-rose-700/60 bg-rose-950/50 text-rose-200 hover:bg-rose-900/60'
												: 'border-sky-700/60 bg-sky-950/60 text-sky-200 hover:bg-sky-900/60'}"
										>
											{p.action.label}
										</button>
									{:else if p.source !== 'PLUGIN' && p.source !== 'CLASSPATH'}
										<button
											type="button"
											title="Edit Java source"
											onclick={() => {
												requestedEditorFile = p.name;
												if (mainView === 'stream') mainView = 'code';
											}}
											class="shrink-0 rounded-md border border-indigo-700/60 bg-indigo-950/50 px-2 py-1 text-[11px] font-medium text-indigo-200 hover:bg-indigo-900/60 transition cursor-pointer"
										>
											Edit
										</button>
									{/if}
								</div>
							{/each}
						</div>
					</div>
				{:else if activeTab === 'tuner'}
					{#if tunables.length === 0}
						<div class="flex-1 flex items-center justify-center text-center py-12">
							<p class="text-xs text-zinc-500">No tunable fields on the active pipeline.</p>
						</div>
					{:else}
						<div class="flex flex-col gap-3">
							{#each tunables as field}
								<div class="rounded-lg border border-zinc-800 bg-zinc-950/80 p-3 flex flex-col gap-2.5">
									<div class="flex items-center justify-between gap-2">
										<span class="text-sm font-medium text-zinc-100 truncate">{field.name}</span>
										<span class="rounded bg-zinc-800 px-1.5 py-0.5 text-[10px] font-mono text-zinc-400">
											{field.type}
										</span>
									</div>

									<div class="flex flex-col gap-2">
										{#each field.values as tv}
											{#if field.type === 'boolean' || field.type === 'Boolean'}
												<label class="flex items-center justify-between text-xs text-zinc-300 cursor-pointer">
													<span class="font-mono text-zinc-400">{tv.value}</span>
													<input
														type="checkbox"
														checked={tv.value === 'true'}
														onchange={(e) =>
															updateTunable(field.name, tv.index, String(e.currentTarget.checked))}
														class="h-4 w-4 rounded border-zinc-700 bg-zinc-900 accent-sky-500 cursor-pointer"
													/>
												</label>
											{:else if isNumericType(field)}
												{@const numVal = Number(tv.value) || 0}
												{@const bounds = getBounds(field.name, numVal)}
												{@const step = isDecimalType(field) ? 0.1 : 1}
												<div class="flex flex-col gap-1.5">
													<div class="flex items-center gap-2">
														{#if field.values.length > 1}
															<span class="text-[11px] font-mono text-zinc-500 w-6">[{tv.index}]</span>
														{/if}
														<input
															type="range"
															min={bounds.min}
															max={bounds.max}
															{step}
															value={numVal}
															oninput={(e) =>
																updateTunable(field.name, tv.index, e.currentTarget.value)}
															class="flex-1 accent-sky-500 cursor-pointer"
														/>
														<input
															type="number"
															{step}
															value={tv.value}
															onchange={(e) =>
																updateTunable(field.name, tv.index, e.currentTarget.value)}
															class="w-20 rounded border border-zinc-700 bg-zinc-900 px-2 py-1 text-xs font-mono text-zinc-100 text-right focus:border-sky-500 focus:outline-none"
														/>
													</div>
													{#if tv.index === 0}
														<div class="flex items-center justify-end gap-1.5 text-[10px] text-zinc-500 font-mono">
															<span>Range:</span>
															<input
																type="number"
																value={bounds.min}
																onchange={(e) =>
																	setBounds(field.name, Number(e.currentTarget.value), bounds.max)}
																class="w-14 rounded border border-zinc-800 bg-zinc-900 px-1 py-0.5 text-center text-zinc-300"
															/>
															<span>..</span>
															<input
																type="number"
																value={bounds.max}
																onchange={(e) =>
																	setBounds(field.name, bounds.min, Number(e.currentTarget.value))}
																class="w-14 rounded border border-zinc-800 bg-zinc-900 px-1 py-0.5 text-center text-zinc-300"
															/>
														</div>
													{/if}
												</div>
											{:else}
												<div class="flex items-center gap-2">
													{#if field.values.length > 1}
														<span class="text-[11px] font-mono text-zinc-500 w-6">[{tv.index}]</span>
													{/if}
													<input
														type="text"
														value={tv.value}
														onchange={(e) => updateTunable(field.name, tv.index, e.currentTarget.value)}
														class="flex-1 rounded border border-zinc-700 bg-zinc-900 px-2.5 py-1 text-xs font-mono text-zinc-100 focus:border-sky-500 focus:outline-none"
													/>
												</div>
											{/if}
										{/each}
									</div>
								</div>
							{/each}
						</div>
					{/if}
				{:else}
					<!-- Build Workspace Tab -->
					<div class="flex items-center justify-between rounded-lg border border-zinc-800 bg-zinc-950/70 px-3 py-2 text-xs">
						<span class="text-zinc-400">
							Java Compilation:
							<span class={workspace?.javaCompilationEnabled ? 'text-emerald-400 font-medium' : 'text-zinc-500'}>
								{workspace?.javaCompilationEnabled ? 'Enabled' : 'Disabled'}
							</span>
						</span>
						<button
							type="button"
							onclick={toggleJavaCompilation}
							disabled={projectBusy || !workspace}
							class="rounded border border-zinc-700 bg-zinc-800 px-2 py-1 text-[11px] text-zinc-200 hover:bg-zinc-700 cursor-pointer disabled:opacity-50"
						>
							{workspace?.javaCompilationEnabled ? 'Disable' : 'Enable'}
						</button>
					</div>

					<button
						onclick={triggerBuild}
						disabled={status?.buildRunning || !workspace?.javaCompilationEnabled}
						class="w-full rounded-lg bg-sky-600 px-3 py-2 text-sm font-medium text-white hover:bg-sky-500 disabled:opacity-50 transition cursor-pointer"
					>
						{status?.buildRunning ? 'Building Java Files...' : 'Build Java Files'}
					</button>

					{#if buildStatus}
						<div class="rounded-lg border border-zinc-800 bg-zinc-950 p-3 text-xs flex-1 flex flex-col min-h-0">
							<div
								class="font-semibold mb-2 {buildStatus === 'SUCCESS'
									? 'text-emerald-400'
									: buildStatus === 'FAILED'
										? 'text-rose-400'
										: 'text-sky-400'}"
							>
								Build: {buildStatus}
							</div>
							{#if buildOutput}
								<pre
									class="flex-1 overflow-auto whitespace-pre-wrap text-[11px] font-mono text-zinc-300 leading-relaxed">{buildOutput}</pre>
							{/if}
						</div>
					{:else}
						<p class="text-xs text-zinc-500">
							Trigger a workspace Java build to recompile pipelines without restarting the server.
						</p>
					{/if}
				{/if}
			</div>
		</aside>
		</div>
	</main>

	{#if showCreateSource}
		<div class="fixed inset-0 z-50 flex items-center justify-center bg-black/70 backdrop-blur-xs p-4">
			<div class="w-full max-w-lg rounded-xl border border-zinc-700 bg-zinc-900 shadow-2xl overflow-hidden">
				<div class="flex items-center justify-between border-b border-zinc-800 px-5 py-3.5">
					<h2 class="text-sm font-semibold text-zinc-100">Create Input Source</h2>
					<button
						type="button"
						onclick={() => (showCreateSource = false)}
						class="text-zinc-400 hover:text-zinc-100 text-sm cursor-pointer"
					>
						✕
					</button>
				</div>

				<!-- Source Type Tabs -->
				<div class="grid grid-cols-4 border-b border-zinc-800 bg-zinc-950/60 text-xs font-medium">
					{#each [
						{ id: 'image', label: 'Image' },
						{ id: 'video', label: 'Video' },
						{ id: 'camera', label: 'Camera' },
						{ id: 'http', label: 'HTTP' }
					] as tab}
						<button
							type="button"
							onclick={() => {
								createSourceType = tab.id as 'image' | 'video' | 'camera' | 'http';
								createSourceError = null;
								if (tab.id === 'camera' && cameras.length === 0) refreshCameras();
							}}
							class="py-2.5 text-center border-b-2 transition cursor-pointer {createSourceType === tab.id
								? 'border-sky-500 text-sky-400 bg-zinc-900'
								: 'border-transparent text-zinc-400 hover:text-zinc-200'}"
						>
							{tab.label}
						</button>
					{/each}
				</div>

				<form onsubmit={submitCreateSource} class="p-5 flex flex-col gap-4 text-sm">
					{#if createSourceType === 'image' || createSourceType === 'video'}
						<div class="flex flex-col gap-1.5">
							<label for="src-file" class="text-xs font-medium text-zinc-400">
								Upload {createSourceType === 'image' ? 'Image' : 'Video'} File
							</label>
							<input
								id="src-file"
								type="file"
								accept={createSourceType === 'image' ? 'image/*' : 'video/*'}
								onchange={handleFileUpload}
								class="block w-full text-xs text-zinc-300 file:mr-3 file:rounded-md file:border file:border-zinc-700 file:bg-zinc-800 file:px-3 file:py-1.5 file:text-xs file:font-medium file:text-zinc-100 hover:file:bg-zinc-700 cursor-pointer"
							/>
							{#if uploadingFile}
								<span class="text-xs text-sky-400">Uploading...</span>
							{/if}
						</div>

						<div class="flex flex-col gap-1.5">
							<label for="src-path" class="text-xs font-medium text-zinc-400">
								Or Server File Path
							</label>
							<input
								id="src-path"
								type="text"
								bind:value={filePath}
								placeholder={createSourceType === 'image' ? 'C:\\path\\to\\image.jpg' : 'C:\\path\\to\\video.mp4'}
								required
								class="rounded-lg border border-zinc-700 bg-zinc-950 px-3 py-2 text-xs font-mono text-zinc-100 focus:border-sky-500 focus:outline-none"
							/>
						</div>

						<div class="grid grid-cols-2 gap-3">
							<div class="flex flex-col gap-1.5">
								<label for="src-w" class="text-xs font-medium text-zinc-400">Width (0 = original)</label>
								<input
									id="src-w"
									type="number"
									min="0"
									bind:value={sourceWidth}
									class="rounded-lg border border-zinc-700 bg-zinc-950 px-3 py-1.5 text-xs font-mono text-zinc-100 focus:border-sky-500 focus:outline-none"
								/>
							</div>
							<div class="flex flex-col gap-1.5">
								<label for="src-h" class="text-xs font-medium text-zinc-400">Height (0 = original)</label>
								<input
									id="src-h"
									type="number"
									min="0"
									bind:value={sourceHeight}
									class="rounded-lg border border-zinc-700 bg-zinc-950 px-3 py-1.5 text-xs font-mono text-zinc-100 focus:border-sky-500 focus:outline-none"
								/>
							</div>
						</div>
					{:else if createSourceType === 'http'}
						<div class="flex flex-col gap-1.5">
							<label for="http-url" class="text-xs font-medium text-zinc-400">MJPEG / HTTP Stream URL</label>
							<input
								id="http-url"
								type="url"
								bind:value={httpUrl}
								placeholder="http://192.168.1.50:1181/stream.mjpg"
								required
								class="rounded-lg border border-zinc-700 bg-zinc-950 px-3 py-2 text-xs font-mono text-zinc-100 focus:border-sky-500 focus:outline-none"
							/>
						</div>
					{:else if createSourceType === 'camera'}
						<div class="flex flex-col gap-1.5">
							<div class="flex items-center justify-between">
								<label for="cam-dev" class="text-xs font-medium text-zinc-400">USB Camera</label>
								<button
									type="button"
									onclick={refreshCameras}
									disabled={loadingCameras}
									class="text-[11px] text-sky-400 hover:text-sky-300 cursor-pointer disabled:opacity-50"
								>
									{loadingCameras ? 'Scanning...' : 'Refresh'}
								</button>
							</div>
							{#if cameras.length === 0}
								<div class="rounded-lg border border-zinc-800 bg-zinc-950 px-3 py-2 text-xs text-zinc-500">
									{loadingCameras ? 'Scanning USB cameras...' : 'No USB cameras detected'}
								</div>
							{:else}
								<select
									id="cam-dev"
									value={selectedCameraDev ?? ''}
									onchange={(e) => selectCameraDevice(Number(e.currentTarget.value))}
									class="rounded-lg border border-zinc-700 bg-zinc-950 px-3 py-2 text-xs text-zinc-100 focus:border-sky-500 focus:outline-none"
								>
									{#each cameras as cam}
										<option value={cam.dev}>{cam.name} (dev {cam.dev})</option>
									{/each}
								</select>
							{/if}
						</div>

						{#if selectedCamera && selectedCamera.modes.length > 0}
							<div class="grid grid-cols-3 gap-2">
								<div class="flex flex-col gap-1">
									<label for="cam-res" class="text-[11px] text-zinc-400">Resolution</label>
									<select
										id="cam-res"
										bind:value={selectedResolution}
										class="rounded-lg border border-zinc-700 bg-zinc-950 px-2 py-1.5 text-xs text-zinc-100"
									>
										{#each cameraResolutions as res}
											<option value={res}>{res}</option>
										{/each}
									</select>
								</div>
								<div class="flex flex-col gap-1">
									<label for="cam-fps" class="text-[11px] text-zinc-400">FPS</label>
									<select
										id="cam-fps"
										bind:value={selectedFps}
										class="rounded-lg border border-zinc-700 bg-zinc-950 px-2 py-1.5 text-xs text-zinc-100"
									>
										{#each cameraFpsOptions as fps}
											<option value={fps}>{fps}</option>
										{/each}
									</select>
								</div>
								<div class="flex flex-col gap-1">
									<label for="cam-pf" class="text-[11px] text-zinc-400">Format</label>
									<select
										id="cam-pf"
										bind:value={selectedPixelFormat}
										class="rounded-lg border border-zinc-700 bg-zinc-950 px-2 py-1.5 text-xs text-zinc-100"
									>
										{#each cameraPixelFormats as pf}
											<option value={pf}>{pf}</option>
										{/each}
									</select>
								</div>
							</div>
						{/if}

						<label class="flex items-center gap-2 text-xs text-zinc-300 cursor-pointer">
							<input type="checkbox" bind:checked={exactPortMatch} class="accent-sky-500" />
							Match to exact USB port
						</label>
					{/if}

					<div class="flex flex-col gap-1.5">
						<label for="src-name" class="text-xs font-medium text-zinc-400">Source Name</label>
						<input
							id="src-name"
							type="text"
							bind:value={sourceName}
							placeholder="Auto-generated if empty"
							class="rounded-lg border border-zinc-700 bg-zinc-950 px-3 py-2 text-xs text-zinc-100 focus:border-sky-500 focus:outline-none"
						/>
					</div>

					<label class="flex items-center gap-2 text-xs text-zinc-300 cursor-pointer">
						<input type="checkbox" bind:checked={selectOnCreate} class="accent-sky-500" />
						Switch to this source immediately
					</label>

					{#if createSourceError}
						<div class="rounded-lg border border-rose-800 bg-rose-950/60 px-3 py-2 text-xs text-rose-300">
							{createSourceError}
						</div>
					{/if}

					<div class="flex justify-end gap-2 pt-2 border-t border-zinc-800">
						<button
							type="button"
							onclick={() => (showCreateSource = false)}
							class="rounded-lg border border-zinc-700 bg-zinc-800 px-3.5 py-1.5 text-xs font-medium text-zinc-200 hover:bg-zinc-700 cursor-pointer"
						>
							Cancel
						</button>
						<button
							type="submit"
							disabled={creatingSource || uploadingFile || (createSourceType === 'camera' && selectedCameraDev === null)}
							class="rounded-lg bg-sky-600 px-4 py-1.5 text-xs font-medium text-white hover:bg-sky-500 disabled:opacity-50 cursor-pointer"
						>
							{creatingSource ? 'Creating...' : 'Create Source'}
						</button>
					</div>
				</form>
			</div>
		</div>
	{/if}

	{#if showSettings}
		<div class="fixed inset-0 z-50 flex items-center justify-center bg-black/70 backdrop-blur-xs p-4">
			<div class="w-full max-w-lg rounded-xl border border-zinc-700 bg-zinc-900 shadow-2xl overflow-hidden">
				<div class="flex items-center justify-between border-b border-zinc-800 px-5 py-3.5">
					<h2 class="text-sm font-semibold text-zinc-100">Settings</h2>
					<button
						type="button"
						onclick={() => (showSettings = false)}
						class="text-zinc-400 hover:text-zinc-100 text-sm cursor-pointer"
					>
						✕
					</button>
				</div>

				{#if configData}
					<form onsubmit={saveSettings} class="p-5 flex flex-col gap-5 text-sm max-h-[80vh] overflow-y-auto">
						<!-- Input Sources -->
						<div class="flex flex-col gap-3">
							<h3 class="text-xs font-semibold uppercase tracking-wider text-zinc-400">Input Sources</h3>
							<label class="flex items-center gap-2 text-xs text-zinc-200 cursor-pointer">
								<input type="checkbox" bind:checked={configData.pauseOnImages} class="accent-sky-500" />
								Pause automatically with Image Sources
							</label>
							<div class="grid grid-cols-2 gap-3">
								<div class="flex flex-col gap-1">
									<label for="cfg-cam-open" class="text-[11px] text-zinc-400">Camera start timeout (s)</label>
									<input
										id="cfg-cam-open"
										type="number"
										step="0.1"
										min="0.1"
										max="60"
										bind:value={configData.webcamOpenTimeoutSec}
										class="rounded-lg border border-zinc-700 bg-zinc-950 px-3 py-1.5 text-xs font-mono text-zinc-100"
									/>
								</div>
								<div class="flex flex-col gap-1">
									<label for="cfg-cam-frame" class="text-[11px] text-zinc-400">New frame timeout (s)</label>
									<input
										id="cfg-cam-frame"
										type="number"
										step="0.1"
										min="0.1"
										max="60"
										bind:value={configData.webcamNewFrameTimeoutSec}
										class="rounded-lg border border-zinc-700 bg-zinc-950 px-3 py-1.5 text-xs font-mono text-zinc-100"
									/>
								</div>
							</div>
						</div>

						<!-- Processing -->
						<div class="flex flex-col gap-3 border-t border-zinc-800 pt-4">
							<h3 class="text-xs font-semibold uppercase tracking-wider text-zinc-400">Processing</h3>
							<div class="grid grid-cols-2 gap-3">
								<div class="flex flex-col gap-1">
									<label for="cfg-max-fps" class="text-[11px] text-zinc-400">Pipeline Max FPS</label>
									<select
										id="cfg-max-fps"
										bind:value={configData.pipelineMaxFps}
										class="rounded-lg border border-zinc-700 bg-zinc-950 px-2.5 py-1.5 text-xs text-zinc-100"
									>
										{#each configData.options.pipelineFps as opt}
											<option value={opt.name}>{opt.label}</option>
										{/each}
									</select>
								</div>
								<div class="flex flex-col gap-1">
									<label for="cfg-timeout" class="text-[11px] text-zinc-400">Pipeline Process Timeout</label>
									<select
										id="cfg-timeout"
										bind:value={configData.pipelineTimeout}
										class="rounded-lg border border-zinc-700 bg-zinc-950 px-2.5 py-1.5 text-xs text-zinc-100"
									>
										{#each configData.options.pipelineTimeout as opt}
											<option value={opt.name}>{opt.label}</option>
										{/each}
									</select>
								</div>
							</div>

							<div class="grid grid-cols-3 gap-2">
								<div class="flex flex-col gap-1">
									<label for="cfg-rec-w" class="text-[11px] text-zinc-400">Rec Width</label>
									<input
										id="cfg-rec-w"
										type="number"
										min="16"
										bind:value={configData.videoRecordingSize.width}
										class="rounded-lg border border-zinc-700 bg-zinc-950 px-2.5 py-1.5 text-xs font-mono text-zinc-100"
									/>
								</div>
								<div class="flex flex-col gap-1">
									<label for="cfg-rec-h" class="text-[11px] text-zinc-400">Rec Height</label>
									<input
										id="cfg-rec-h"
										type="number"
										min="16"
										bind:value={configData.videoRecordingSize.height}
										class="rounded-lg border border-zinc-700 bg-zinc-950 px-2.5 py-1.5 text-xs font-mono text-zinc-100"
									/>
								</div>
								<div class="flex flex-col gap-1">
									<label for="cfg-rec-fps" class="text-[11px] text-zinc-400">Rec FPS</label>
									<select
										id="cfg-rec-fps"
										bind:value={configData.videoRecordingFps}
										class="rounded-lg border border-zinc-700 bg-zinc-950 px-2 py-1.5 text-xs text-zinc-100"
									>
										{#each configData.options.pipelineFps as opt}
											<option value={opt.name}>{opt.label}</option>
										{/each}
									</select>
								</div>
							</div>
						</div>

						<!-- Workspace / Security -->
						<div class="flex flex-col gap-2.5 border-t border-zinc-800 pt-4">
							<h3 class="text-xs font-semibold uppercase tracking-wider text-zinc-400">Workspace</h3>
							<div class="rounded-lg border border-zinc-800 bg-zinc-950 px-3 py-2 text-[11px] font-mono text-zinc-400 truncate" title={configData.workspacePath}>
								{configData.workspacePath}
							</div>
							<label class="flex items-center gap-2 text-xs text-zinc-200 cursor-pointer">
								<input type="checkbox" bind:checked={configData.autoAcceptSuperAccessOnTrusted} class="accent-sky-500" />
								Auto-accept SuperAccess on trusted plugins
							</label>
						</div>

						{#if settingsError}
							<div class="rounded-lg border border-rose-800 bg-rose-950/60 px-3 py-2 text-xs text-rose-300">
								{settingsError}
							</div>
						{/if}

						<div class="flex justify-end gap-2 pt-2 border-t border-zinc-800">
							<button
								type="button"
								onclick={() => (showSettings = false)}
								class="rounded-lg border border-zinc-700 bg-zinc-800 px-3.5 py-1.5 text-xs font-medium text-zinc-200 hover:bg-zinc-700 cursor-pointer"
							>
								Cancel
							</button>
							<button
								type="submit"
								disabled={savingConfig}
								class="rounded-lg bg-sky-600 px-4 py-1.5 text-xs font-medium text-white hover:bg-sky-500 disabled:opacity-50 cursor-pointer"
							>
								{savingConfig ? 'Saving...' : 'Save Settings'}
							</button>
						</div>
					</form>
				{:else}
					<div class="p-6 text-xs text-zinc-400">
						{settingsError ?? 'Loading configuration...'}
					</div>
				{/if}
			</div>
		</div>
	{/if}

	<ProjectsModal
		open={showProjectModal}
		{workspace}
		onClose={() => (showProjectModal = false)}
		onWorkspaceUpdated={(ws) => (workspace = ws)}
	/>

	<WorkspaceActionModal
		action={activeWorkspaceAction}
		endpoint={activeActionEndpoint}
		onClose={() => (activeWorkspaceAction = null)}
		onCompleted={(msg, openUrl) => {
			if (msg) showActionToast(msg, true);
			handleActionOpenUrl(openUrl);
		}}
	/>

	<SuperAccessModal
		prompt={pendingSuperAccessPrompts[0] ?? null}
		onRespond={respondToSuperAccess}
	/>

	{#if actionToast}
		<div
			class="fixed bottom-4 right-4 z-[70] max-w-sm rounded-lg border px-4 py-2.5 text-xs shadow-xl flex items-center gap-3 {actionToast.ok
				? 'border-emerald-700/70 bg-emerald-950/90 text-emerald-200'
				: 'border-rose-700/70 bg-rose-950/90 text-rose-200'}"
		>
			<span class="flex-1">{actionToast.message}</span>
			<button
				type="button"
				onclick={() => (actionToast = null)}
				class="text-zinc-400 hover:text-zinc-100 cursor-pointer"
			>
				✕
			</button>
		</div>
	{/if}
</div>
