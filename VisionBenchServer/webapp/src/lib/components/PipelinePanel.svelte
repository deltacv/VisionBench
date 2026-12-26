<script lang="ts">
	import type { PipelineInfo, SourceItemInfo, WorkspaceActionInfo } from '../types';

	let {
		sources,
		sourceItems,
		activeSource,
		pipelines,
		activePipelineIndex,
		workspaceActions,
		onSelectSource,
		onDeleteSource,
		onOpenCreateSource,
		onSelectPipeline,
		onTriggerPipelineAction,
		onTriggerWorkspaceAction,
		onEditPipeline
	}: {
		sources: string[];
		sourceItems: SourceItemInfo[];
		activeSource: string;
		pipelines: PipelineInfo[];
		activePipelineIndex: number;
		workspaceActions: WorkspaceActionInfo[];
		onSelectSource: (name: string) => void;
		onDeleteSource: (name: string) => void;
		onOpenCreateSource: () => void;
		onSelectPipeline: (index: number) => void;
		onTriggerPipelineAction: (p: PipelineInfo) => void;
		onTriggerWorkspaceAction: (act: WorkspaceActionInfo) => void;
		onEditPipeline: (name: string) => void;
	} = $props();

	let pipelineFilter = $state('');
	let showPipelineNewMenu = $state(false);

	const activeSourceItem = $derived(
		sourceItems.find((s) => s.name === activeSource) ?? null
	);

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
</script>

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
	<select
		id="source-select"
		value={activeSource}
		onchange={(e) => onSelectSource(e.currentTarget.value)}
		class="rounded-lg border border-zinc-700 bg-zinc-950 px-3 py-2 text-sm text-zinc-100 focus:border-sky-500 focus:outline-none"
	>
		{#each sources as src}
			<option value={src} selected={src === activeSource}>{src}</option>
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

	<input
		type="text"
		bind:value={pipelineFilter}
		placeholder="Filter pipelines..."
		class="rounded-lg border border-zinc-700 bg-zinc-950 px-3 py-1.5 text-xs text-zinc-100 placeholder:text-zinc-500 focus:border-sky-500 focus:outline-none"
	/>

	<div class="flex flex-col gap-1.5 overflow-y-auto max-h-[46vh] pr-1">
		{#each filteredPipelines as p}
			{@const isActive = p.index === activePipelineIndex}
			<div
				class="w-full rounded-lg border transition flex items-center justify-between gap-2 px-3 py-2 {isActive
					? 'border-sky-500 bg-sky-500/15 text-white'
					: 'border-zinc-800 bg-zinc-950/70 text-zinc-300 hover:border-zinc-700 hover:bg-zinc-800/70'}"
			>
				<button
					type="button"
					onclick={() => onSelectPipeline(p.index)}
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
						onclick={() => onTriggerPipelineAction(p)}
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
						onclick={() => onEditPipeline(p.name)}
						class="shrink-0 rounded-md border border-indigo-700/60 bg-indigo-950/50 px-2 py-1 text-[11px] font-medium text-indigo-200 hover:bg-indigo-900/60 transition cursor-pointer"
					>
						Edit
					</button>
				{/if}
			</div>
		{/each}
	</div>
</div>
