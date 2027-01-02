<script lang="ts">
	import ApiIcon from './ApiIcon.svelte';
	import { computePipelinePrefixes } from '../pipelineDisambiguation';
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
		activePipelineName = '',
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
		activePipelineName?: string;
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
	let sourceFilterEdited = $state(false);
	let pipelineFilter = $state('');
	let pipelineFilterEdited = $state(false);
	let showPipelineNewMenu = $state(false);

	const activeSourceItem = $derived(
		sourceItems.find((s) => s.name === activeSource) ?? null
	);

	const activePipeline = $derived(
		pipelines.find((p) => p.index === activePipelineIndex) ?? null
	);

	const pipelinePrefixes = $derived(computePipelinePrefixes(pipelines));

	const normalizedSources = $derived.by(() => {
		const byName = new Map(sourceItems.map((item) => [item.name, item]));
		return sources.map((name) => byName.get(name) ?? { name, type: '', isDefault: false });
	});

	const filteredSources = $derived.by(() => {
		if (!sourceFilterEdited) return normalizedSources;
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
		if (!pipelineFilterEdited) return pipelines;
		const q = pipelineFilter.trim().toLowerCase();
		if (!q) return pipelines;
		return pipelines.filter(
			(p) =>
				p.name.toLowerCase().includes(q) ||
				p.fullName.toLowerCase().includes(q) ||
				p.source.toLowerCase().includes(q)
		);
	});

	function toggleSection(section: 'source' | 'pipeline') {
		if (expandedSection === section) {
			expandedSection = null;
			if (section === 'source') {
				sourceFilter = '';
				sourceFilterEdited = false;
			} else {
				pipelineFilter = '';
				pipelineFilterEdited = false;
			}
		} else {
			expandedSection = section;
			if (section === 'source') {
				sourceFilter = activeSource || '';
				sourceFilterEdited = false;
			} else {
				pipelineFilter = activePipeline?.name ?? '';
				pipelineFilterEdited = false;
			}
		}
	}

	function autofocusAndSelect(node: HTMLInputElement) {
		queueMicrotask(() => {
			node.focus();
			node.select();
		});
	}

	function pipelineSourceTitle(p: PipelineInfo): string {
		if (p.source === 'CLASSPATH') return 'Core pipeline';
		if (p.source === 'PLUGIN') return 'Plugin pipeline';
		return 'Java pipeline';
	}

	function pipelineSourceIcon(p: PipelineInfo): string {
		if (p.source === 'CLASSPATH') return 'lock';
		if (p.source === 'PLUGIN') return 'graph';
		return 'code';
	}

	function sourceKindClass(p: PipelineInfo): string {
		if (p.source === 'CLASSPATH') return 'text-zinc-500';
		if (p.source === 'PLUGIN') return 'text-sky-400';
		return 'text-indigo-400';
	}

	function sourceIconKind(type?: string | null): 'image' | 'camera' | 'video' | 'http' | 'other' {
		const t = type?.toLowerCase() ?? '';
		if (t.includes('image')) return 'image';
		if (t.includes('camera')) return 'camera';
		if (t.includes('video')) return 'video';
		if (t.includes('http')) return 'http';
		return 'other';
	}
</script>

{#snippet sourceIcon(type?: string | null, active = false)}
	{@const kind = sourceIconKind(type)}
	<span
		class="shrink-0 inline-flex items-center justify-center {active ? 'text-sky-400' : 'text-zinc-400'}"
		title={type ?? undefined}
		aria-hidden="true"
	>
		{#if kind === 'image'}
			<svg class="w-3.5 h-3.5" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round">
				<rect width="18" height="18" x="3" y="3" rx="2" ry="2" />
				<circle cx="9" cy="9" r="2" />
				<path d="m21 15-3.086-3.086a2 2 0 0 0-2.828 0L6 21" />
			</svg>
		{:else if kind === 'camera'}
			<svg class="w-3.5 h-3.5" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round">
				<path d="M14.5 4h-5L7 7H4a2 2 0 0 0-2 2v9a2 2 0 0 0 2 2h16a2 2 0 0 0 2-2V9a2 2 0 0 0-2-2h-3l-2.5-3z" />
				<circle cx="12" cy="13" r="3" />
			</svg>
		{:else if kind === 'video'}
			<svg class="w-3.5 h-3.5" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round">
				<path d="m16 13 5.223 3.482a.5.5 0 0 0 .777-.416V7.87a.5.5 0 0 0-.752-.432L16 10.5" />
				<rect x="2" y="6" width="14" height="12" rx="2" />
			</svg>
		{:else if kind === 'http'}
			<svg class="w-3.5 h-3.5" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round">
				<circle cx="12" cy="12" r="10" />
				<path d="M12 2a14.5 14.5 0 0 0 0 20 14.5 14.5 0 0 0 0-20" />
				<path d="M2 12h20" />
			</svg>
		{:else}
			<svg class="w-3.5 h-3.5" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round">
				<rect width="18" height="18" x="3" y="3" rx="2" />
				<path d="M8 12h8" />
			</svg>
		{/if}
	</span>
{/snippet}

<!-- Input Source (Collapsible) -->
<div class="flex flex-col gap-1.5">
	<div class="flex items-center justify-between">
		<span class="text-xs font-medium uppercase tracking-wider text-zinc-400">
			Input Source ({sources.length})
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
		{#if expandedSection === 'source'}
			<div class="flex items-center justify-between gap-2 px-3 py-2 bg-zinc-900/60">
				<input
					use:autofocusAndSelect
					type="text"
					bind:value={sourceFilter}
					oninput={() => (sourceFilterEdited = true)}
					onkeydown={(e) => {
						if (e.key === 'Escape') toggleSection('source');
					}}
					placeholder="Search sources..."
					class="flex-1 min-w-0 bg-transparent text-sm text-zinc-100 placeholder:text-zinc-500 focus:outline-none"
				/>
				<button
					type="button"
					onclick={() => toggleSection('source')}
					aria-label="Collapse sources list"
					aria-expanded="true"
					class="shrink-0 text-sky-400 hover:text-sky-300 cursor-pointer"
				>
					<svg
						class="h-4 w-4 rotate-180 transition-transform duration-150"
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

			<div class="border-t border-zinc-800/90 bg-zinc-950/95">
				<div class="max-h-[38vh] overflow-y-auto divide-y divide-zinc-800/50">
					{#each filteredSources as src (src.name)}
						{@const isActive = src.name === activeSource}
						<div
							class="group flex items-center justify-between gap-2 px-3 py-1.5 transition {isActive
								? 'bg-sky-500/12 text-white'
								: 'text-zinc-300 hover:bg-zinc-900/90'}"
						>
							<button
								type="button"
								onclick={() => {
									onSelectSource(src.name);
									sourceFilter = src.name;
									sourceFilterEdited = false;
								}}
								class="flex-1 min-w-0 flex items-center gap-2 text-left cursor-pointer py-0.5"
							>
								{@render sourceIcon(src.type, isActive)}
								<span class="text-xs font-medium truncate {isActive ? 'text-sky-200' : ''}">
									{src.name}
								</span>
							</button>
							{#if !src.isDefault}
								<button
									type="button"
									title="Delete {src.name}"
									aria-label="Delete {src.name}"
									onclick={() => onDeleteSource(src.name)}
									class="shrink-0 rounded p-1 text-zinc-400 opacity-0 group-hover:opacity-100 focus-visible:opacity-100 hover:bg-rose-950/60 hover:text-rose-300 transition cursor-pointer"
								>
									<svg class="w-3.5 h-3.5" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
										<path d="M3 6h18" />
										<path d="M19 6v14c0 1-1 2-2 2H7c-1 0-2-1-2-2V6" />
										<path d="M8 6V4c0-1 1-2 2-2h4c1 0 2 1 2 2v2" />
									</svg>
								</button>
							{/if}
						</div>
					{:else}
						<div class="px-3 py-3 text-xs text-zinc-500 text-center">No matching sources</div>
					{/each}
				</div>
			</div>
		{:else}
			<button
				type="button"
				onclick={() => toggleSection('source')}
				aria-expanded="false"
				class="w-full flex items-center justify-between gap-2 px-3 py-2 text-left hover:bg-zinc-900/80 transition cursor-pointer"
			>
				<div class="min-w-0 flex-1 flex items-center gap-2">
					{#if activeSourceItem?.type}
						{@render sourceIcon(activeSourceItem.type, false)}
					{/if}
					<span class="text-sm font-medium text-zinc-100 truncate">
						{activeSource || 'No source selected'}
					</span>
				</div>
				<svg
					class="h-4 w-4 shrink-0 text-zinc-400 transition-transform duration-150"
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
					Locked by {pipelineControl.ownerLabel}
				</span>
				{#if pipelineControl.canRelease}
					<button
						type="button"
						onclick={onReleasePipelineControl}
						class="shrink-0 rounded border border-amber-500/40 bg-amber-500/15 px-2 py-0.5 text-[11px] font-medium text-amber-200 hover:bg-amber-500/25 transition cursor-pointer"
					>
						Unlock
					</button>
				{/if}
			</div>
		{/if}
		{#if expandedSection === 'pipeline'}
			<div class="flex items-center justify-between gap-2 px-3 py-2 bg-zinc-900/60">
				<input
					use:autofocusAndSelect
					type="text"
					bind:value={pipelineFilter}
					oninput={() => (pipelineFilterEdited = true)}
					onkeydown={(e) => {
						if (e.key === 'Escape') toggleSection('pipeline');
					}}
					placeholder="Search pipelines..."
					class="flex-1 min-w-0 bg-transparent text-sm text-zinc-100 placeholder:text-zinc-500 focus:outline-none"
				/>
				<button
					type="button"
					onclick={() => toggleSection('pipeline')}
					aria-label="Collapse pipelines list"
					aria-expanded="true"
					class="shrink-0 text-sky-400 hover:text-sky-300 cursor-pointer"
				>
					<svg
						class="h-4 w-4 rotate-180 transition-transform duration-150"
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

			<div class="border-t border-zinc-800/90 bg-zinc-950/95 flex flex-col min-h-0">
				<div class="overflow-y-auto max-h-[42vh] divide-y divide-zinc-800/50">
					{#each filteredPipelines as p (p.index)}
						{@const isActive = p.index === activePipelineIndex}
						{@const prefix = pipelinePrefixes.get(p.index) ?? ''}
						<div
							class="group w-full transition flex items-center justify-between gap-2 px-3 py-1.5 {isActive
								? 'bg-sky-500/12 text-white'
								: 'text-zinc-300 hover:bg-zinc-900/90'}"
						>
							<button
								type="button"
								title={p.action?.tooltip ? `${p.fullName} — ${p.action.tooltip}` : p.fullName}
								onclick={() => {
									onSelectPipeline(p.index);
									pipelineFilter = p.name;
									pipelineFilterEdited = false;
								}}
								class="flex-1 min-w-0 text-left cursor-pointer flex items-center gap-2 py-0.5"
							>
								<span class="shrink-0 {sourceKindClass(p)}" title={pipelineSourceTitle(p)}>
									<ApiIcon name={pipelineSourceIcon(p)} />
								</span>
								<span class="min-w-0 flex-1 flex items-baseline">
									{#if prefix}
										<span class="text-xs text-zinc-500 truncate min-w-0">{prefix}</span>
									{/if}
									<span class="text-xs font-medium shrink-0 max-w-[80%] truncate {isActive ? 'text-sky-200' : ''}">
										{p.name}
									</span>
								</span>
							</button>
							{#if p.action}
								<button
									type="button"
									title={p.action.tooltip ?? p.action.label}
									aria-label={p.action.label}
									onclick={() => onTriggerPipelineAction(p)}
									class="shrink-0 rounded p-1 opacity-0 group-hover:opacity-100 focus-visible:opacity-100 transition cursor-pointer {p.action.destructive
										? 'text-zinc-400 hover:bg-rose-950/60 hover:text-rose-300'
										: 'text-zinc-400 hover:bg-sky-950/60 hover:text-sky-300'}"
								>
									<ApiIcon name={p.action.icon ?? (p.action.destructive ? 'trash' : 'edit')} />
								</button>
							{:else if p.source !== 'PLUGIN' && p.source !== 'CLASSPATH'}
								<button
									type="button"
									title="Edit Java source"
									aria-label="Edit {p.name}"
									onclick={() => onEditPipeline(p.name)}
									class="shrink-0 rounded p-1 text-zinc-400 opacity-0 group-hover:opacity-100 focus-visible:opacity-100 hover:bg-indigo-950/60 hover:text-indigo-300 transition cursor-pointer"
								>
									<ApiIcon name="edit" />
								</button>
							{/if}
						</div>
					{:else}
						<div class="px-3 py-3 text-xs text-zinc-500 text-center">No matching pipelines</div>
					{/each}
				</div>
			</div>
		{:else}
			{@const activePrefix = activePipeline ? (pipelinePrefixes.get(activePipeline.index) ?? '') : ''}
			<div class="flex items-center justify-between gap-2 px-3 py-2 {pipelineControl ? '' : 'hover:bg-zinc-900/80'} transition">
				<button
					type="button"
					disabled={Boolean(pipelineControl)}
					title={activePipeline?.fullName ?? undefined}
					onclick={() => toggleSection('pipeline')}
					aria-expanded="false"
					class="flex-1 min-w-0 flex items-center gap-2 text-left {pipelineControl ? 'cursor-not-allowed opacity-70' : 'cursor-pointer'}"
				>
					{#if activePipeline}
						<span class="shrink-0 {sourceKindClass(activePipeline)}" title={pipelineSourceTitle(activePipeline)}>
							<ApiIcon name={pipelineSourceIcon(activePipeline)} />
						</span>
					{/if}
					<span class="min-w-0 flex-1 flex items-baseline">
						{#if activePrefix}
							<span class="text-xs text-zinc-500 truncate min-w-0">{activePrefix}</span>
						{/if}
						<span class="text-sm font-medium text-zinc-100 shrink-0 max-w-[80%] truncate">
							{activePipeline?.name ?? (pipelineControl ? (activePipelineName || pipelineControl.reason) : 'No pipeline selected')}
						</span>
					</span>
				</button>

				{#if activePipeline?.action}
					<button
						type="button"
						title={activePipeline.action.tooltip ?? activePipeline.action.label}
						aria-label={activePipeline.action.label}
						onclick={() => activePipeline && onTriggerPipelineAction(activePipeline)}
						class="shrink-0 rounded p-1 transition cursor-pointer {activePipeline.action.destructive
							? 'text-zinc-400 hover:bg-rose-950/60 hover:text-rose-300'
							: 'text-zinc-400 hover:bg-sky-950/60 hover:text-sky-300'}"
					>
						<ApiIcon name={activePipeline.action.icon ?? (activePipeline.action.destructive ? 'trash' : 'edit')} />
					</button>
				{:else if activePipeline && activePipeline.source !== 'PLUGIN' && activePipeline.source !== 'CLASSPATH'}
					<button
						type="button"
						title="Edit Java source"
						aria-label="Edit {activePipeline.name}"
						onclick={() => activePipeline && onEditPipeline(activePipeline.name)}
						class="shrink-0 rounded p-1 text-zinc-400 hover:bg-indigo-950/60 hover:text-indigo-300 transition cursor-pointer"
					>
						<ApiIcon name="edit" />
					</button>
				{/if}

				<button
					type="button"
					disabled={Boolean(pipelineControl)}
					onclick={() => toggleSection('pipeline')}
					aria-label="Toggle pipelines list"
					aria-expanded="false"
					class="shrink-0 text-zinc-400 {pipelineControl ? 'cursor-not-allowed opacity-50' : 'hover:text-zinc-200 cursor-pointer'}"
				>
					<svg
						class="h-4 w-4 transition-transform duration-150"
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
		{/if}
	</div>
</div>
