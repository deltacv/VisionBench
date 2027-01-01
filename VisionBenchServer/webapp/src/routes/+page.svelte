<script lang="ts">
	import { onMount } from 'svelte';
	import type { PipelineInfo, WorkspaceActionInfo } from '../lib/types';
	import { createBenchClient } from '../lib/benchClient.svelte';
	import TopBar from '../lib/components/TopBar.svelte';
	import StreamViewport from '../lib/components/StreamViewport.svelte';
	import PipelinePanel from '../lib/components/PipelinePanel.svelte';
	import TunerPanel from '../lib/components/TunerPanel.svelte';
	import CodeEditorPanel from '../lib/components/CodeEditorPanel.svelte';
	import CreateSourceModal from '../lib/components/CreateSourceModal.svelte';
	import SettingsModal from '../lib/components/SettingsModal.svelte';
	import ProjectsModal from '../lib/components/ProjectsModal.svelte';
	import WorkspaceActionModal from '../lib/components/WorkspaceActionModal.svelte';
	import SuperAccessModal from '../lib/components/SuperAccessModal.svelte';
	import RecoveryModal from '../lib/components/RecoveryModal.svelte';
	import ToastHost from '../lib/components/ToastHost.svelte';
	import { showToast } from '../lib/toast.svelte';

	const bench = createBenchClient();

	let streamNonce = $state(0);
	let activeTab = $state<'controls' | 'tuner'>('controls');
	let copiedStreamUrl = $state(false);
	let mainView = $state<'stream' | 'split' | 'code'>('stream');
	let requestedEditorFile = $state<string | null>(null);
	let dismissedRecoverySig = $state('');

	const recoveryItems = $derived(bench.workspace?.recoveryItems ?? []);
	const recoverySig = $derived(recoveryItems.map((i) => i.id).join('|'));
	const visibleRecoveryItems = $derived(
		recoveryItems.length > 0 && recoverySig !== dismissedRecoverySig ? recoveryItems : []
	);
	let splitRightPercent = $state(34);
	let resizingSplit = $state(false);
	let mainContainer: HTMLElement | undefined = $state();

	let showCreateSource = $state(false);
	let showSettings = $state(false);
	let showProjectModal = $state(false);

	let activeWorkspaceAction = $state<WorkspaceActionInfo | null>(null);
	let activeActionEndpoint = $state('/api/workspace/action');

	const streamUrl = $derived.by(() => {
		if (!bench.status) return '';
		const proto = typeof window !== 'undefined' && window.location.protocol === 'https:' ? 'https:' : 'http:';
		const host = typeof window !== 'undefined' ? window.location.hostname : 'localhost';
		return `${proto}//${host}:${bench.status.mjpegPort}/stream.mjpg?t=${streamNonce}`;
	});

	const fpsSparklinePoints = $derived.by(() => {
		if (bench.fpsHistory.length < 2) return '';
		const maxFps = Math.max(30, ...bench.fpsHistory);
		const w = 120;
		const h = 24;
		return bench.fpsHistory
			.map((v, i) => {
				const x = (i / (bench.fpsHistory.length - 1)) * w;
				const y = h - Math.min(1, v / maxFps) * (h - 4) - 2;
				return `${x.toFixed(1)},${y.toFixed(1)}`;
			})
			.join(' ');
	});

	function handleActionOpenUrl(openUrl?: string | null) {
		if (!openUrl) return;
		if (openUrl.startsWith('#code:')) {
			requestedEditorFile = openUrl.slice('#code:'.length);
			if (mainView === 'stream') mainView = 'split';
		}
	}

	async function triggerWorkspaceAction(act: WorkspaceActionInfo) {
		if ((act.fields?.length ?? 0) > 0 || Boolean(act.confirmMessage)) {
			activeActionEndpoint = '/api/workspace/action';
			activeWorkspaceAction = act;
			return;
		}
		const result = await bench.executeWorkspaceAction(act.id);
		if (!result.ok) {
			showToast(result.error ?? 'Action failed', 'error');
		} else {
			if (result.message) showToast(result.message, 'success');
			handleActionOpenUrl(result.openUrl);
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
		const result = await bench.executePipelineAction(p.index);
		if (!result.ok) {
			showToast(result.error ?? 'Pipeline action failed', 'error');
		} else {
			if (result.message) showToast(result.message, 'success');
			handleActionOpenUrl(result.openUrl);
		}
	}

	async function copyStreamUrl() {
		if (!streamUrl) return;
		try {
			await navigator.clipboard.writeText(streamUrl.split('?')[0]);
			copiedStreamUrl = true;
			setTimeout(() => (copiedStreamUrl = false), 1500);
		} catch {
			showToast('Failed to copy stream URL', 'error');
		}
	}

	function startSplitResize(e: MouseEvent) {
		if (!mainContainer) return;
		e.preventDefault();
		resizingSplit = true;
		const rect = mainContainer.getBoundingClientRect();

		function onMove(ev: MouseEvent) {
			if (rect.width <= 0) return;
			const rightPx = rect.right - ev.clientX;
			const pct = (rightPx / rect.width) * 100;
			splitRightPercent = Math.max(22, Math.min(55, pct));
		}

		function onUp() {
			resizingSplit = false;
			window.removeEventListener('mousemove', onMove);
			window.removeEventListener('mouseup', onUp);
		}

		window.addEventListener('mousemove', onMove);
		window.addEventListener('mouseup', onUp);
	}

	onMount(() => {
		bench.fetchAll();
		bench.connectWebSocket();
		const onNotification = (ev: Event) => {
			const detail = (ev as CustomEvent<{
				title?: string | null;
				message?: string;
				level?: string;
			}>).detail;
			if (!detail?.message) return;
			const kind =
				detail.level === 'error'
					? 'error'
					: detail.level === 'success'
						? 'success'
						: 'info';
			const text = detail.title ? `${detail.title}: ${detail.message}` : detail.message;
			showToast(text, kind);
		};
		const onServerReconnected = () => {
			streamNonce += 1;
		};
		window.addEventListener('visionbench:notification', onNotification);
		window.addEventListener('visionbench:serverReconnected', onServerReconnected);
		return () => {
			window.removeEventListener('visionbench:notification', onNotification);
			window.removeEventListener('visionbench:serverReconnected', onServerReconnected);
		};
	});
</script>

<div class="min-h-screen lg:h-screen lg:overflow-hidden bg-zinc-950 text-zinc-100 flex flex-col selection:bg-sky-500/30">
	<TopBar
		status={bench.status}
		workspace={bench.workspace}
		{fpsSparklinePoints}
		{mainView}
		onChangeView={(v) => (mainView = v)}
		onOpenProjects={() => {
			showProjectModal = true;
			bench.refreshWorkspace();
		}}
		onOpenSettings={() => (showSettings = true)}
	/>

	<main
		bind:this={mainContainer}
		style="--split-right: {splitRightPercent}%"
		class="flex-1 min-h-0 flex flex-col lg:flex-row {mainView === 'split' ? 'gap-4 lg:gap-0' : 'gap-4'} p-4 max-w-[1800px] w-full mx-auto {resizingSplit ? 'select-none' : ''}"
	>
		<div
			class="{mainView === 'stream'
				? 'lg:flex-1 lg:w-2/3'
				: 'flex-1'} min-w-0 min-h-0 flex flex-col {resizingSplit ? 'pointer-events-none' : ''}"
		>
			{#if mainView === 'stream'}
				<StreamViewport
					status={bench.status}
					wsConnected={bench.wsConnected}
					{streamUrl}
					{copiedStreamUrl}
					onToggleOverlay={bench.toggleOverlay}
					onCopyUrl={copyStreamUrl}
					onReload={() => (streamNonce += 1)}
					onTogglePause={bench.togglePause}
				/>
			{/if}

			<div class="{mainView === 'stream' ? 'hidden' : 'flex flex-col flex-1 min-h-0'}">
				<CodeEditorPanel
					workspaceName={bench.workspace?.name ?? 'Scratchpad'}
					requestedFile={requestedEditorFile}
					onRequestedFileHandled={() => (requestedEditorFile = null)}
					onTriggerBuild={bench.triggerBuild}
				/>
			</div>
		</div>

		{#if mainView === 'split'}
			<button
				type="button"
				aria-label="Resize split view"
				onmousedown={startSplitResize}
				class="hidden lg:flex w-4 shrink-0 cursor-col-resize items-center justify-center group focus:outline-none"
			>
				<span
					class="w-0.5 h-12 rounded-full transition {resizingSplit
						? 'bg-sky-400 h-20'
						: 'bg-zinc-800 group-hover:bg-sky-500'}"
				></span>
			</button>
		{/if}

		<div
			class="{mainView === 'code'
				? 'hidden'
				: mainView === 'split'
					? 'w-full lg:w-[var(--split-right)] shrink-0 flex flex-col gap-4 min-h-0'
					: 'w-full lg:w-1/3 shrink-0 flex flex-col gap-4 min-h-0'} {resizingSplit ? 'pointer-events-none' : ''}"
		>
			{#if mainView === 'split'}
				<div class="h-[260px] shrink-0 flex flex-col min-h-0">
					<StreamViewport
						status={bench.status}
						wsConnected={bench.wsConnected}
						{streamUrl}
						{copiedStreamUrl}
						compact={true}
						onToggleOverlay={bench.toggleOverlay}
						onCopyUrl={copyStreamUrl}
						onReload={() => (streamNonce += 1)}
						onTogglePause={bench.togglePause}
					/>
				</div>
			{/if}

			<aside class="flex-1 flex flex-col rounded-xl border border-zinc-800 bg-zinc-900 overflow-hidden shadow-lg min-h-0">
				<nav class="grid grid-cols-2 border-b border-zinc-800 bg-zinc-950/60 text-xs font-medium">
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
						Tuner ({bench.tunables.length})
					</button>
				</nav>

				<div class="flex-1 p-4 overflow-y-auto max-h-[78vh] flex flex-col gap-4">
					{#if activeTab === 'controls'}
						<PipelinePanel
							sources={bench.sources}
							sourceItems={bench.sourceItems}
							activeSource={bench.status?.activeSource ?? ''}
							pipelines={bench.pipelines}
							activePipelineIndex={bench.status?.activePipelineIndex ?? -1}
							activePipelineName={bench.status?.activePipeline ?? ''}
							pipelineControl={bench.status?.pipelineControl ?? null}
							workspaceActions={bench.workspace?.actions ?? []}
							onSelectSource={bench.selectSource}
							onDeleteSource={bench.deleteSource}
							onOpenCreateSource={() => (showCreateSource = true)}
							onSelectPipeline={bench.selectPipeline}
							onReleasePipelineControl={bench.releasePipelineControl}
							onTriggerPipelineAction={triggerPipelineAction}
							onTriggerWorkspaceAction={triggerWorkspaceAction}
							onEditPipeline={(name) => {
								requestedEditorFile = name;
								if (mainView === 'stream') mainView = 'code';
							}}
						/>
					{:else}
						<TunerPanel
							tunables={bench.tunables}
							onUpdateTunable={bench.updateTunable}
						/>
					{/if}
				</div>
			</aside>
		</div>
	</main>

	<CreateSourceModal
		open={showCreateSource}
		onClose={() => (showCreateSource = false)}
	/>

	<SettingsModal
		open={showSettings}
		onClose={() => (showSettings = false)}
	/>

	<ProjectsModal
		open={showProjectModal}
		workspace={bench.workspace}
		onClose={() => (showProjectModal = false)}
		onWorkspaceUpdated={(ws) => (bench.workspace = ws)}
	/>

	<WorkspaceActionModal
		action={activeWorkspaceAction}
		endpoint={activeActionEndpoint}
		onClose={() => (activeWorkspaceAction = null)}
		onCompleted={(msg, openUrl) => {
			if (msg) showToast(msg, 'success');
			handleActionOpenUrl(openUrl);
		}}
	/>

	<SuperAccessModal
		prompt={bench.pendingSuperAccessPrompts[0] ?? null}
		onRespond={bench.respondToSuperAccess}
	/>

	<RecoveryModal
		items={visibleRecoveryItems}
		onRecover={async (ids) => {
			const ok = await bench.recoverWorkspaceItems(ids);
			if (ok) {
				showToast(`Recovered ${ids.length} unsaved file${ids.length === 1 ? '' : 's'}`, 'success');
			} else {
				showToast('Failed to recover selected items', 'error');
			}
		}}
		onDiscardAll={async () => {
			await bench.discardWorkspaceRecovery();
			showToast('Discarded recovery snapshots', 'info');
		}}
		onDismiss={() => {
			dismissedRecoverySig = recoverySig;
		}}
	/>

	<ToastHost />
</div>
