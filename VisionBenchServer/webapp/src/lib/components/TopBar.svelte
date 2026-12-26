<script lang="ts">
	import type { Status, WorkspaceData } from '../types';

	interface Props {
		status: Status | null;
		workspace: WorkspaceData | null;
		wsConnected: boolean;
		fpsSparklinePoints: string;
		mainView: 'stream' | 'split' | 'code';
		onChangeView: (view: 'stream' | 'split' | 'code') => void;
		onOpenProjects: () => void;
		onOpenSettings: () => void;
	}

	let {
		status,
		workspace,
		wsConnected,
		fpsSparklinePoints,
		mainView,
		onChangeView,
		onOpenProjects,
		onOpenSettings
	}: Props = $props();
</script>

<header
	class="sticky top-0 z-20 border-b border-zinc-800/80 bg-zinc-900/95 backdrop-blur px-4 py-2 flex flex-wrap items-center justify-between gap-3"
>
	<!-- Left: Brand + Project Switcher -->
	<div class="flex items-center gap-3 min-w-0">
		<div class="flex items-center gap-2.5">
			<div
				class="h-7 w-7 rounded-lg bg-gradient-to-br from-sky-500 to-indigo-600 flex items-center justify-center font-bold text-white text-xs shadow-sm shadow-sky-500/20 shrink-0"
			>
				VB
			</div>
			<div class="flex items-center gap-2">
				<span class="text-sm font-semibold tracking-tight text-white">VisionBench</span>
				<span class="hidden sm:inline rounded bg-zinc-800 px-1.5 py-0.5 text-[10px] font-mono text-zinc-400">
					{status?.version ?? 'connecting...'}
				</span>
			</div>
		</div>

		<span class="text-zinc-700 hidden sm:inline">/</span>

		<button
			type="button"
			onclick={onOpenProjects}
			class="flex items-center gap-2 rounded-lg border px-2.5 py-1 text-xs font-medium transition cursor-pointer max-w-[230px] {workspace?.isDefault
				? 'border-zinc-700/80 bg-zinc-800/70 text-zinc-300 hover:bg-zinc-800'
				: 'border-sky-500/40 bg-sky-500/10 text-sky-200 hover:bg-sky-500/20'}"
			title="Switch or manage projects"
		>
			<svg class="w-3.5 h-3.5 text-sky-400 shrink-0" viewBox="0 0 20 20" fill="currentColor">
				<path
					d="M2 6a2 2 0 012-2h5l2 2h5a2 2 0 012 2v6a2 2 0 01-2 2H4a2 2 0 01-2-2V6z"
				/>
			</svg>
			<span class="truncate">{workspace?.name ?? 'Scratchpad'}</span>
			<span class="text-[10px] text-zinc-400 shrink-0">▾</span>
		</button>

		<div class="inline-flex rounded-lg border border-zinc-800 bg-zinc-950/80 p-0.5 text-xs font-medium">
			{#each [
				{ id: 'stream', label: 'Stream' },
				{ id: 'split', label: 'Split' },
				{ id: 'code', label: 'Code' }
			] as item (item.id)}
				<button
					type="button"
					onclick={() => onChangeView(item.id as 'stream' | 'split' | 'code')}
					class="rounded-md px-2.5 py-1 transition cursor-pointer {mainView === item.id
						? 'bg-sky-600 text-white shadow-xs'
						: 'text-zinc-400 hover:text-zinc-200'}"
				>
					{item.label}
				</button>
			{/each}
		</div>
	</div>

	<!-- Right: Live Status, Telemetry & Settings -->
	<div class="flex items-center gap-2 text-xs font-mono">
		<div
			class="flex items-center gap-1.5 rounded-lg border border-zinc-800 bg-zinc-950/70 px-2.5 py-1 text-[11px] font-sans {wsConnected
				? 'text-emerald-400'
				: 'text-amber-400'}"
		>
			<span
				class="h-1.5 w-1.5 rounded-full {wsConnected ? 'bg-emerald-400' : 'bg-amber-400 animate-pulse'}"
			></span>
			<span class="hidden md:inline">{wsConnected ? 'Live' : 'Reconnecting'}</span>
		</div>

		{#if fpsSparklinePoints}
			<div class="hidden xl:flex items-center rounded-lg border border-zinc-800 bg-zinc-950/70 px-2 py-1">
				<svg width="96" height="20" class="overflow-visible">
					<polyline
						fill="none"
						stroke="#34d399"
						stroke-width="1.6"
						stroke-linecap="round"
						stroke-linejoin="round"
						points={fpsSparklinePoints}
					/>
				</svg>
			</div>
		{/if}

		<div class="rounded-lg border border-zinc-800 bg-zinc-950/70 px-2.5 py-1">
			<span class="text-zinc-500">FPS</span>
			<span class="ml-1 font-semibold text-emerald-400">
				{status ? status.fps.toFixed(1) : '--'}
			</span>
		</div>
		<div class="rounded-lg border border-zinc-800 bg-zinc-950/70 px-2.5 py-1 hidden sm:block">
			<span class="text-zinc-500">PIPE</span>
			<span class="ml-1 font-semibold text-sky-400">{status?.pipelineMs ?? '--'}ms</span>
		</div>
		<div class="rounded-lg border border-zinc-800 bg-zinc-950/70 px-2.5 py-1 hidden md:block">
			<span class="text-zinc-500">OVH</span>
			<span class="ml-1 font-semibold {(status?.overheadMs ?? 0) > 25 ? 'text-amber-400' : 'text-zinc-200'}">
				{status?.overheadMs ?? '--'}ms
			</span>
		</div>

		<button
			type="button"
			onclick={onOpenSettings}
			class="rounded-lg border border-zinc-700 bg-zinc-800 px-2.5 py-1 font-sans text-xs font-medium text-zinc-200 hover:bg-zinc-700 transition cursor-pointer"
		>
			Settings
		</button>
	</div>
</header>
