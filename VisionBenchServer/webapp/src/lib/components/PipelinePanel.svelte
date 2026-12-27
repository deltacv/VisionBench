<script lang="ts">
	import type {
		PipelineControlInfo,
		PipelineInfo,
		SourceItemInfo,
		WorkspaceActionInfo
	} from '../types';

	let {
		sources,
		sourceItems,
		activeSource,
		pipelines,
		activePipelineIndex,
		pipelineControl = null,
		workspaceActions,
		onSelectSource,
		onDeleteSource,
		onOpenCreateSource,
		onSelectPipeline,
		onReleasePipelineControl,
		onTriggerPipelineAction,
		onTriggerWorkspaceAction,
		onEditPipeline
	}: {
		sources: string[];
		sourceItems: SourceItemInfo[];
		activeSource: string;
		pipelines: PipelineInfo[];
		activePipelineIndex: number;
		pipelineControl?: PipelineControlInfo | null;
		workspaceActions: WorkspaceActionInfo[];
		onSelectSource: (name: string) => void;
		onDeleteSource: (name: string) => void;
		onOpenCreateSource: () => void;
		onSelectPipeline: (index: number) => void;
		onReleasePipelineControl: () => void;
		onTriggerPipelineAction: (p: PipelineInfo) => void;
		onTriggerWorkspaceAction: (act: WorkspaceActionInfo) => void;
		onEditPipeline: (name: string) => void;
	} = $props();

	let expandedSection = $state<'source' | 'pipeline' | null>(null);

	$effect(() => {
		if (pipelineControl && expandedSection === 'pipeline') {
			expandedSection = null;
		}
	});
	let sourceFilter = $state('');
	let pipelineFilter = $state('');
	let showPipelineNewMenu = $state(false);

	const activeSourceItem = $derived(
		sourceItems.find((s) => s.name === activeSource) ?? null
	);

	const activePipeline = $derived(
		pipelines.find((p) => p.index === activePipelineIndex) ?? null
	);

	const normalizedSources = $derived.by(() => {
		const byName = new Map(sourceItems.map((item) => [item.name, item]));
		return sources.map((name) => byName.get(name) ?? { name, type: '', isDefault: false });
	});

	const filteredSources = $derived.by(() => {
		const q = sourceFilter.trim().toLowerCase();
		if (!q) return normalizedSources;
		return normalizedSources.filter(
			(s) => s.name.toLowerCase().includes(q) || s.type.toLowerCase().includes(q)
		);
	});

	const groupedWorkspaceActions = $derived.by(() => {
		const groups: Record<string, WorkspaceActionInfo[]> = {};
		for (const act of workspaceActions) {
			const owner = act.owner || 'Plugins';
			if (!groups[owner]) groups[owner] = [];
			groups[owner].push(act);
		}
		return Object.entries(groups);
	});

	const filteredPipelines = $derived.by(() => {
		const q = pipelineFilter.trim().toLowerCase();
		if (!q) return pipelines;
		return pipelines.filter(
			(p) => p.name.toLowerCase().includes(q) || p.source.toLowerCase().includes(q)
		);
	});

	function toggleSection(section: 'source' | 'pipeline') {
		expandedSection = expandedSection === section ? null : section;
	}

	function sourceKindLabel(p: PipelineInfo): string {
		if (p.source === 'CLASSPATH') return 'CORE';
		if (p.source === 'PLUGIN') return 'PLUGIN';
		return 'JAVA';
	}

	function sourceKindClass(p: PipelineInfo): string {
		if (p.source === 'CLASSPATH') return 'text-zinc-500';
		if (p.source === 'PLUGIN') return 'text-sky-400';
		return 'text-indigo-400';
	}
</script>

<!-- Input Source (Collapsible) -->
<div class="flex flex-col gap-1.5">
	<div class="flex items-center justify-between">
		<span class="text-xs font-medium uppercase tracking-wider text-zinc-400">
			Input Source
		</span>
		<div class="flex items-center gap-1.5">
			{#if activeSourceItem && !activeSourceItem.isDefault}
				<button
					type="button"
					onclick={() => onDeleteSource(activeSourceItem.name)}
					title="Delete selected source"
					class="rounded border border-rose-800/70 bg-rose-950/60 px-2 py-0.5 text-[11px] font-medium text-rose-300 hover:bg-rose-900/70 transition cursor-pointer"
				>
					Delete
				</button>
			{/if}
			<button
				type="button"
				onclick={onOpenCreateSource}
				class="rounded border border-sky-700/70 bg-sky-950/60 px-2 py-0.5 text-[11px] font-medium text-sky-300 hover:bg-sky-900/70 transition cursor-pointer"
			>
				+ New Source
			</button>
		</div>
	</div>

	<div class="rounded-lg border {expandedSection === 'source' ? 'border-sky-500/70' : 'border-zinc-700/90'} bg-zinc-950 overflow-hidden transition-colors">
		<button
			type="button"
			onclick={() => toggleSection('source')}
			aria-expanded={expandedSection === 'source'}
			class="w-full flex items-center justify-between gap-2 px-3 py-2 text-left hover:bg-zinc-900/80 transition cursor-pointer"
		>
			<div class="min-w-0 flex-1 flex items-center justify-between gap-2">
				<span class="text-sm font-medium text-zinc-100 truncate">
					{activeSource || 'No source selected'}
				</span>
				{#if activeSourceItem?.type}
					<span class="shrink-0 text-[10px] font-mono uppercase text-zinc-500">
						{activeSourceItem.type}
					</span>
				{/if}
			</div>
			<svg
				class="h-4 w-4 shrink-0 text-zinc-400 transition-transform duration-150 {expandedSection === 'source' ? 'rotate-180 text-sky-400' : ''}"
				viewBox="0 0 24 24"
				fill="none"
				stroke="currentColor"
				stroke-width="2"
				stroke-linecap="round"
				stroke-linejoin="round"
				aria-hidden="true"
			>
				<path d="m6 9 6 6 6-6" />
			</svg>
		</button>

		{#if expandedSection === 'source'}
			<div class="border-t border-zinc-800/90 bg-zinc-950/95">
				{#if sources.length > 5}
					<div class="p-2 border-b border-zinc-800/70">
						<input
							type="text"
							bind:value={sourceFilter}
							placeholder="Filter sources..."
							class="w-full rounded-md border border-zinc-800 bg-zinc-900/80 px-2.5 py-1 text-xs text-zinc-100 placeholder:text-zinc-500 focus:border-sky-500 focus:outline-none"
						/>
					</div>
				{/if}
				<div class="max-h-[38vh] overflow-y-auto divide-y divide-zinc-800/50">
					{#each filteredSources as src (src.name)}
						{@const isActive = src.name === activeSource}
						<div
							class="flex items-center justify-between gap-2 px-3 py-1.5 transition {isActive
								? 'bg-sky-500/12 text-white'
								: 'text-zinc-300 hover:bg-zinc-900/90'}"
						>
							<button
								type="button"
								onclick={() => {
									onSelectSource(src.name);
									expandedSection = null;
								}}
								class="flex-1 min-w-0 flex items-center justify-between gap-2 text-left cursor-pointer py-0.5"
							>
								<span class="text-xs font-medium truncate {isActive ? 'text-sky-200' : ''}">
									{src.name}
								</span>
								{#if src.type}
									<span class="shrink-0 text-[10px] font-mono uppercase text-zinc-500">
										{src.type}
									</span>
								{/if}
							</button>
							{#if !src.isDefault}
								<button
									type="button"
									title="Delete {src.name}"
									onclick={() => onDeleteSource(src.name)}
									class="shrink-0 rounded px-1.5 py-0.5 text-[11px] text-rose-400/80 hover:bg-rose-950/60 hover:text-rose-300 transition cursor-pointer"
								>
									Delete
								</button>
							{/if}
						</div>
					{:else}
						<div class="px-3 py-3 text-xs text-zinc-500 text-center">No matching sources</div>
					{/each}
				</div>
			</div>
		{/if}
	</div>
</div>

<!-- Pipelines (Collapsible) -->
<div class="flex flex-col gap-1.5 flex-1 min-h-0">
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
										onclick={() => {
											showPipelineNewMenu = false;
											onTriggerWorkspaceAction(act);
										}}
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

	<div class="rounded-lg border {pipelineControl ? 'border-amber-600/50 opacity-85' : expandedSection === 'pipeline' ? 'border-sky-500/70' : 'border-zinc-700/90'} bg-zinc-950 overflow-hidden transition-colors flex flex-col min-h-0">
		{#if pipelineControl}
			<div class="flex items-center justify-between gap-2 border-b border-amber-500/20 bg-amber-500/10 px-3 py-1.5">
				<span class="min-w-0 truncate text-[11px] text-amber-300" title="{pipelineControl.ownerLabel}: {pipelineControl.reason}">
					Locked by {pipelineControl.ownerLabel} ({pipelineControl.reason})
				</span>
				{#if pipelineControl.canRelease}
					<button
						type="button"
						onclick={onReleasePipelineControl}
						class="shrink-0 rounded border border-amber-500/40 bg-amber-500/15 px-2 py-0.5 text-[11px] font-medium text-amber-200 hover:bg-amber-500/25 transition cursor-pointer"
					>
						Stop / Unlock
					</button>
				{/if}
			</div>
		{/if}
		<div class="flex items-center justify-between gap-2 px-3 py-2 {pipelineControl ? '' : 'hover:bg-zinc-900/80'} transition">
			<button
				type="button"
				disabled={Boolean(pipelineControl)}
				onclick={() => toggleSection('pipeline')}
				aria-expanded={expandedSection === 'pipeline'}
				class="flex-1 min-w-0 flex items-center justify-between gap-2 text-left {pipelineControl ? 'cursor-not-allowed opacity-70' : 'cursor-pointer'}"
			>
				<span class="text-sm font-medium text-zinc-100 truncate">
					{activePipeline?.name ?? 'No pipeline selected'}
				</span>
				{#if activePipeline}
					<span class="shrink-0 text-[10px] font-mono {sourceKindClass(activePipeline)}">
						{sourceKindLabel(activePipeline)}
					</span>
				{/if}
			</button>

			{#if activePipeline?.action}
				<button
					type="button"
					title={activePipeline.action.tooltip ?? activePipeline.action.label}
					onclick={() => activePipeline && onTriggerPipelineAction(activePipeline)}
					class="shrink-0 rounded border px-2 py-0.5 text-[11px] font-medium transition cursor-pointer {activePipeline.action.destructive
						? 'border-rose-700/60 bg-rose-950/50 text-rose-200 hover:bg-rose-900/60'
						: 'border-sky-700/60 bg-sky-950/60 text-sky-200 hover:bg-sky-900/60'}"
				>
					{activePipeline.action.label}
				</button>
			{:else if activePipeline && activePipeline.source !== 'PLUGIN' && activePipeline.source !== 'CLASSPATH'}
				<button
					type="button"
					title="Edit Java source"
					onclick={() => activePipeline && onEditPipeline(activePipeline.name)}
					class="shrink-0 rounded border border-indigo-700/60 bg-indigo-950/50 px-2 py-0.5 text-[11px] font-medium text-indigo-200 hover:bg-indigo-900/60 transition cursor-pointer"
				>
					Edit
				</button>
			{/if}

			<button
				type="button"
				onclick={() => toggleSection('pipeline')}
				aria-label="Toggle pipelines list"
				aria-expanded={expandedSection === 'pipeline'}
				class="shrink-0 text-zinc-400 hover:text-zinc-200 cursor-pointer"
			>
				<svg
					class="h-4 w-4 transition-transform duration-150 {expandedSection === 'pipeline' ? 'rotate-180 text-sky-400' : ''}"
					viewBox="0 0 24 24"
					fill="none"
					stroke="currentColor"
					stroke-width="2"
					stroke-linecap="round"
					stroke-linejoin="round"
					aria-hidden="true"
				>
					<path d="m6 9 6 6 6-6" />
				</svg>
			</button>
		</div>

		{#if expandedSection === 'pipeline'}
			<div class="border-t border-zinc-800/90 bg-zinc-950/95 flex flex-col min-h-0">
				<div class="p-2 border-b border-zinc-800/70">
					<input
						type="text"
						bind:value={pipelineFilter}
						placeholder="Filter pipelines..."
						class="w-full rounded-md border border-zinc-800 bg-zinc-900/80 px-2.5 py-1 text-xs text-zinc-100 placeholder:text-zinc-500 focus:border-sky-500 focus:outline-none"
					/>
				</div>

				<div class="overflow-y-auto max-h-[42vh] divide-y divide-zinc-800/50">
					{#each filteredPipelines as p (p.index)}
						{@const isActive = p.index === activePipelineIndex}
						<div
							class="w-full transition flex items-center justify-between gap-2 px-3 py-1.5 {isActive
								? 'bg-sky-500/12 text-white'
								: 'text-zinc-300 hover:bg-zinc-900/90'}"
						>
							<button
								type="button"
								onclick={() => {
									onSelectPipeline(p.index);
									expandedSection = null;
								}}
								class="flex-1 min-w-0 text-left cursor-pointer flex items-center justify-between gap-2 py-0.5"
							>
								<span class="text-xs font-medium truncate {isActive ? 'text-sky-200' : ''}">
									{p.name}
								</span>
								<span class="shrink-0 text-[10px] font-mono {sourceKindClass(p)}">
									{sourceKindLabel(p)}
								</span>
							</button>
							{#if p.action}
								<button
									type="button"
									title={p.action.tooltip ?? p.action.label}
									onclick={() => onTriggerPipelineAction(p)}
									class="shrink-0 rounded border px-2 py-0.5 text-[11px] font-medium transition cursor-pointer {p.action.destructive
										? 'border-rose-700/60 bg-rose-950/50 text-rose-200 hover:bg-rose-900/60'
										: 'border-sky-700/60 bg-sky-950/60 text-sky-200 hover:bg-sky-900/60'}"
								>
									{p.action.label}
								</button>
							{:else if p.source !== 'PLUGIN' && p.source !== 'CLASSPATH'}
								<button
									type="button"
									title="Edit Java source"
									onclick={() => onEditPipeline(p.name)}
									class="shrink-0 rounded border border-indigo-700/60 bg-indigo-950/50 px-2 py-0.5 text-[11px] font-medium text-indigo-200 hover:bg-indigo-900/60 transition cursor-pointer"
								>
									Edit
								</button>
							{/if}
						</div>
					{:else}
						<div class="px-3 py-3 text-xs text-zinc-500 text-center">No matching pipelines</div>
					{/each}
				</div>
			</div>
		{/if}
	</div>
</div>
