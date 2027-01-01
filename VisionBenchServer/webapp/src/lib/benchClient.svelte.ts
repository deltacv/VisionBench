import type {
	PipelineInfo,
	SourceItemInfo,
	Status,
	SuperAccessPromptInfo,
	TunableFieldInfo,
	WorkspaceData
} from './types';
import { showToast } from './toast.svelte';

export function createBenchClient() {
	let status = $state<Status | null>(null);
	let pipelines = $state<PipelineInfo[]>([]);
	let sources = $state<string[]>([]);
	let sourceItems = $state<SourceItemInfo[]>([]);
	let tunables = $state<TunableFieldInfo[]>([]);
	let workspace = $state<WorkspaceData | null>(null);
	let fpsHistory = $state<number[]>([]);
	let pendingSuperAccessPrompts = $state<SuperAccessPromptInfo[]>([]);

	function pushFpsSample(fps: number) {
		fpsHistory = [...fpsHistory.slice(-29), fps];
	}

	async function pollSuperAccessDaemon() {
		try {
			const res = await fetch('/api/superaccess/pending');
			if (res.ok) {
				const data = await res.json();
				pendingSuperAccessPrompts = Array.isArray(data) ? data : (data.prompts ?? []);
			}
		} catch {
			// Ignore transient poll errors
		}
	}

	async function respondToSuperAccess(id: number, granted: boolean) {
		pendingSuperAccessPrompts = pendingSuperAccessPrompts.filter((p) => p.id !== id);
		await fetch('/api/superaccess/respond', {
			method: 'POST',
			headers: { 'Content-Type': 'application/json' },
			body: JSON.stringify({ id, granted })
		});
		await pollSuperAccessDaemon();
	}

	async function fetchAll() {
		try {
			const [statusRes, pipesRes, sourcesRes, tunablesRes, workspaceRes] = await Promise.all([
				fetch('/api/status'),
				fetch('/api/pipelines'),
				fetch('/api/sources'),
				fetch('/api/tunables'),
				fetch('/api/workspace')
			]);
			pollSuperAccessDaemon();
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
		} catch {
			// Ignore initial fetch network errors; WebSocket reconnect will re-sync
		}
	}

	async function refreshWorkspace() {
		try {
			const res = await fetch('/api/workspace');
			if (res.ok) {
				workspace = await res.json();
			}
		} catch {
			// Ignore network errors
		}
	}

	let wsDisposed = false;
	let activeWs: WebSocket | null = null;
	let wsReconnectTimer: ReturnType<typeof setTimeout> | null = null;
	let wsConnected = $state(false);
	let hasConnectedOnce = false;
	let needsReconnectNotify = false;

	function disconnectWebSocket() {
		wsDisposed = true;
		wsConnected = false;
		if (wsReconnectTimer) {
			clearTimeout(wsReconnectTimer);
			wsReconnectTimer = null;
		}
		if (activeWs) {
			activeWs.close();
			activeWs = null;
		}
	}

	function connectWebSocket() {
		wsDisposed = false;
		if (wsReconnectTimer) {
			clearTimeout(wsReconnectTimer);
			wsReconnectTimer = null;
		}
		if (activeWs && (activeWs.readyState === WebSocket.OPEN || activeWs.readyState === WebSocket.CONNECTING)) {
			return;
		}
		const proto = window.location.protocol === 'https:' ? 'wss:' : 'ws:';
		const ws = new WebSocket(`${proto}//${window.location.host}/ws`);
		activeWs = ws;

		ws.onopen = () => {
			if (wsDisposed) {
				ws.close();
				return;
			}
			wsConnected = true;
			hasConnectedOnce = true;
			pollSuperAccessDaemon();
		};

		ws.onmessage = (ev) => {
			let msg: { type?: string; data?: any; status?: any; tunables?: any; workspace?: any; superAccessPending?: any };
			try {
				msg = JSON.parse(ev.data);
			} catch {
				return;
			}
			switch (msg.type) {
				case 'snapshot':
					status = msg.status;
					if (msg.status) pushFpsSample(msg.status.fps);
					tunables = msg.tunables ?? [];
					if (msg.workspace) workspace = msg.workspace;
					if (msg.superAccessPending) pollSuperAccessDaemon();
					if (needsReconnectNotify && typeof window !== 'undefined') {
						needsReconnectNotify = false;
						window.dispatchEvent(new CustomEvent('visionbench:serverReconnected'));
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
				case 'pipelineControlChange':
					if (status) {
						status = {
							...status,
							pipelineControl: msg.data?.control ?? null
						};
					}
					break;
				case 'pipelineListRefresh':
					fetch('/api/pipelines')
						.then((r) => (r.ok ? r.json() : null))
						.then((d) => {
							if (d) pipelines = d.pipelines ?? [];
						})
						.catch(() => {});
					break;
				case 'sourcesUpdated':
					sources = msg.data.sources ?? [];
					sourceItems = msg.data.items ?? [];
					break;
				case 'workspaceUpdated':
					workspace = msg.data ?? null;
					break;
				case 'superAccessCheckPending':
					pollSuperAccessDaemon();
					break;
				case 'fileEditorDirty':
					if (typeof window !== 'undefined' && msg.data?.path) {
						window.dispatchEvent(
							new CustomEvent('visionbench:fileEditorDirty', { detail: msg.data })
						);
					}
					break;
				case 'notification':
					if (typeof window !== 'undefined' && msg.data?.message) {
						window.dispatchEvent(
							new CustomEvent('visionbench:notification', { detail: msg.data })
						);
					}
					break;
				case 'tunablesUpdated':
					tunables = msg.data.fields ?? [];
					break;
				case 'buildStart':
					if (status) status = { ...status, buildRunning: true };
					showToast('Building workspace...', 'info', {
						key: 'workspace-build',
						durationMs: 0,
						spinning: true
					});
					break;
				case 'buildEnd':
					if (status) status = { ...status, buildRunning: false };
					if (msg.data?.status === 'SUCCESS') {
						showToast('Build succeeded', 'success', {
							key: 'workspace-build',
							durationMs: 3200
						});
					} else if (msg.data?.status === 'FAILED') {
						showToast('Build failed — check diagnostics', 'error', {
							key: 'workspace-build',
							durationMs: 6000
						});
					}
					break;
			}
		};

		ws.onclose = () => {
			if (activeWs === ws) activeWs = null;
			wsConnected = false;
			if (hasConnectedOnce) needsReconnectNotify = true;
			if (!wsDisposed) {
				wsReconnectTimer = setTimeout(connectWebSocket, 1500);
			}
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

	async function releasePipelineControl() {
		await fetch('/api/pipelines/control/release', { method: 'POST' });
	}

	async function triggerBuild() {
		await fetch('/api/workspace/build', { method: 'POST' });
	}

	async function recoverWorkspaceItems(ids: string[]): Promise<boolean> {
		const res = await fetch('/api/workspace/recovery/recover', {
			method: 'POST',
			headers: { 'Content-Type': 'application/json' },
			body: JSON.stringify({ ids })
		});
		const data = await res.json().catch(() => null);
		if (data?.workspace) workspace = data.workspace;
		return res.ok;
	}

	async function discardWorkspaceRecovery(ids?: string[]): Promise<boolean> {
		const res = await fetch('/api/workspace/recovery/discard', {
			method: 'POST',
			headers: { 'Content-Type': 'application/json' },
			body: JSON.stringify(ids ? { ids } : {})
		});
		const data = await res.json().catch(() => null);
		if (data?.workspace) workspace = data.workspace;
		return res.ok;
	}

	async function executeActionRequest(
		endpoint: string,
		payload: Record<string, unknown>,
		fallbackError: string
	): Promise<{ ok: boolean; message?: string; error?: string; openUrl?: string | null }> {
		const res = await fetch(endpoint, {
			method: 'POST',
			headers: { 'Content-Type': 'application/json' },
			body: JSON.stringify(payload)
		});
		const data = await res.json().catch(() => ({}));
		if (!res.ok) {
			return { ok: false, error: data.error ?? fallbackError };
		}
		return { ok: true, message: data.message, openUrl: data.openUrl };
	}

	function executeWorkspaceAction(id: string) {
		return executeActionRequest('/api/workspace/action', { id }, 'Action failed');
	}

	function executePipelineAction(index: number) {
		return executeActionRequest('/api/pipelines/action', { id: String(index), inputs: {} }, 'Pipeline action failed');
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

	return {
		get status() {
			return status;
		},
		get pipelines() {
			return pipelines;
		},
		get sources() {
			return sources;
		},
		get sourceItems() {
			return sourceItems;
		},
		get tunables() {
			return tunables;
		},
		get workspace() {
			return workspace;
		},
		set workspace(ws: WorkspaceData | null) {
			workspace = ws;
		},
		get fpsHistory() {
			return fpsHistory;
		},
		get pendingSuperAccessPrompts() {
			return pendingSuperAccessPrompts;
		},
		get wsConnected() {
			return wsConnected;
		},
		fetchAll,
		refreshWorkspace,
		connectWebSocket,
		disconnectWebSocket,
		selectPipeline,
		selectSource,
		deleteSource,
		togglePause,
		toggleOverlay,
		releasePipelineControl,
		triggerBuild,
		recoverWorkspaceItems,
		discardWorkspaceRecovery,
		executeWorkspaceAction,
		executePipelineAction,
		updateTunable,
		respondToSuperAccess
	};
}