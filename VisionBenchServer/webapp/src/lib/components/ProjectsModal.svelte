<script lang="ts">
	import type { WorkspaceActionInfo, WorkspaceData } from '../types';

	interface Props {
		open: boolean;
		workspace: WorkspaceData | null;
		onClose: () => void;
		onWorkspaceUpdated: (ws: WorkspaceData) => void;
		onRunAction: (action: WorkspaceActionInfo) => void;
	}

	let { open, workspace, onClose, onWorkspaceUpdated, onRunAction }: Props = $props();

	let inlineMode = $state<'none' | 'create' | 'import'>('none');
	let newProjectName = $state('');
	let selectedTemplateId = $state('');
	let importProjectName = $state('');
	let importZipFile = $state<File | null>(null);
	let busy = $state(false);
	let error = $state<string | null>(null);

	$effect(() => {
		if (!selectedTemplateId && workspace?.templates?.length) {
			selectedTemplateId = workspace.templates[0].id;
		}
	});

	const groupedActions = $derived.by(() => {
		const groups: Record<string, WorkspaceActionInfo[]> = {};
		for (const act of workspace?.actions ?? []) {
			const owner = act.owner || 'Plugins';
			if (!groups[owner]) groups[owner] = [];
			groups[owner].push(act);
		}
		return Object.entries(groups);
	});

	async function openProject(name: string) {
		busy = true;
		error = null;
		try {
			const res = await fetch('/api/workspace/open', {
				method: 'POST',
				headers: { 'Content-Type': 'application/json' },
				body: JSON.stringify({ name })
			});
			const data = await res.json().catch(() => ({}));
			if (!res.ok) {
				error = data.error ?? 'Failed to open project';
				return;
			}
			if (data.workspace) onWorkspaceUpdated(data.workspace);
			onClose();
		} finally {
			busy = false;
		}
	}

	async function closeProject() {
		busy = true;
		error = null;
		try {
			const res = await fetch('/api/workspace/close', { method: 'POST' });
			const data = await res.json().catch(() => ({}));
			if (!res.ok) {
				error = data.error ?? 'Failed to close project';
				return;
			}
			if (data.workspace) onWorkspaceUpdated(data.workspace);
		} finally {
			busy = false;
		}
	}

	async function toggleJavaCompilation() {
		if (!workspace) return;
		busy = true;
		error = null;
		try {
			const res = await fetch('/api/workspace/java-compilation', {
				method: 'POST',
				headers: { 'Content-Type': 'application/json' },
				body: JSON.stringify({ enabled: !workspace.javaCompilationEnabled })
			});
			const data = await res.json().catch(() => ({}));
			if (res.ok && data.workspace) {
				onWorkspaceUpdated(data.workspace);
			}
		} finally {
			busy = false;
		}
	}

	function exportZip(name?: string) {
		const q = name ? `?name=${encodeURIComponent(name)}` : '';
		window.open(`/api/workspace/export${q}`, '_blank');
	}

	async function createProject(e: SubmitEvent) {
		e.preventDefault();
		if (!newProjectName.trim() || !selectedTemplateId) return;
		busy = true;
		error = null;
		try {
			const res = await fetch('/api/workspace/create', {
				method: 'POST',
				headers: { 'Content-Type': 'application/json' },
				body: JSON.stringify({
					name: newProjectName.trim(),
					templateId: selectedTemplateId
				})
			});
			const data = await res.json().catch(() => ({}));
			if (!res.ok) {
				error = data.error ?? 'Failed to create project';
				return;
			}
			if (data.workspace) onWorkspaceUpdated(data.workspace);
			newProjectName = '';
			inlineMode = 'none';
			onClose();
		} finally {
			busy = false;
		}
	}

	async function importZip(e: SubmitEvent) {
		e.preventDefault();
		if (!importZipFile) return;
		busy = true;
		error = null;
		try {
			const form = new FormData();
			form.append('file', importZipFile);
			if (importProjectName.trim()) {
				form.append('name', importProjectName.trim());
			}
			form.append('open', 'true');
			const res = await fetch('/api/workspace/import', {
				method: 'POST',
				body: form
			});
			const data = await res.json().catch(() => ({}));
			if (!res.ok) {
				error = data.error ?? 'Failed to import zip';
				return;
			}
			if (data.workspace) onWorkspaceUpdated(data.workspace);
			importZipFile = null;
			importProjectName = '';
			inlineMode = 'none';
			onClose();
		} finally {
			busy = false;
		}
	}

	async function runAction(id: string) {
		busy = true;
		error = null;
		try {
			const res = await fetch('/api/workspace/action', {
				method: 'POST',
				headers: { 'Content-Type': 'application/json' },
				body: JSON.stringify({ id })
			});
			if (!res.ok) {
				const data = await res.json().catch(() => ({}));
				error = data.error ?? 'Action failed';
			}
		} finally {
			busy = false;
		}
	}
</script>

{#if open}
	<div class="fixed inset-0 z-50 flex items-center justify-center bg-black/70 backdrop-blur-xs p-4">
		<div class="w-full max-w-xl rounded-xl border border-zinc-700 bg-zinc-900 shadow-2xl overflow-hidden flex flex-col max-h-[85vh]">
			<!-- Header -->
			<div class="flex items-center justify-between border-b border-zinc-800 px-5 py-3.5">
				<div class="flex items-center gap-2.5">
					<h2 class="text-sm font-semibold text-zinc-100">Projects</h2>
					<span class="rounded bg-zinc-800 px-2 py-0.5 text-[11px] text-zinc-300">
						{workspace?.name ?? 'Scratchpad'}
					</span>
				</div>
				<button
					type="button"
					onclick={onClose}
					class="text-zinc-400 hover:text-zinc-200 text-sm px-2 py-1 cursor-pointer"
				>
					✕
				</button>
			</div>

			<div class="p-5 overflow-y-auto space-y-4">
				{#if error}
					<div class="rounded-lg border border-rose-800 bg-rose-950/60 px-3 py-2 text-xs text-rose-300">
						{error}
					</div>
				{/if}

				<!-- Action Toolbar -->
				<div class="flex flex-wrap items-center justify-between gap-2">
					<div class="flex items-center gap-2">
						<button
							type="button"
							onclick={() => {
								inlineMode = inlineMode === 'create' ? 'none' : 'create';
								error = null;
							}}
							class="rounded-lg px-3 py-1.5 text-xs font-medium transition cursor-pointer {inlineMode === 'create'
								? 'bg-sky-600 text-white'
								: 'bg-sky-600/90 text-white hover:bg-sky-500'}"
						>
							+ New Project
						</button>
						<button
							type="button"
							onclick={() => {
								inlineMode = inlineMode === 'import' ? 'none' : 'import';
								error = null;
							}}
							class="rounded-lg border px-3 py-1.5 text-xs font-medium transition cursor-pointer {inlineMode === 'import'
								? 'border-sky-500 bg-sky-500/15 text-sky-300'
								: 'border-zinc-700 bg-zinc-800 text-zinc-200 hover:bg-zinc-700'}"
						>
							Import .zip
						</button>
					</div>

					<div class="flex items-center gap-2">
						<button
							type="button"
							onclick={toggleJavaCompilation}
							disabled={busy || !workspace}
							class="rounded-lg border px-2.5 py-1.5 text-[11px] font-medium cursor-pointer disabled:opacity-50 {workspace?.javaCompilationEnabled
								? 'border-emerald-700/70 bg-emerald-950/50 text-emerald-300 hover:bg-emerald-900/50'
								: 'border-zinc-700 bg-zinc-800 text-zinc-400 hover:bg-zinc-700'}"
							title="Toggle Java Compilation (ECJ) for active project"
						>
							Java: {workspace?.javaCompilationEnabled ? 'On' : 'Off'}
						</button>
						{#if workspace && !workspace.isDefault}
							<button
								type="button"
								onclick={closeProject}
								disabled={busy}
								class="rounded-lg border border-rose-800/70 bg-rose-950/40 px-2.5 py-1.5 text-[11px] font-medium text-rose-300 hover:bg-rose-900/50 cursor-pointer disabled:opacity-50"
							>
								Close
							</button>
						{/if}
					</div>
				</div>

				<!-- Inline Create Form -->
				{#if inlineMode === 'create'}
					<form onsubmit={createProject} class="rounded-lg border border-sky-500/30 bg-zinc-950/80 p-4 space-y-3">
						<div class="flex items-center justify-between">
							<span class="text-xs font-semibold text-zinc-100">Create New Project</span>
							<button
								type="button"
								onclick={() => (inlineMode = 'none')}
								class="text-xs text-zinc-500 hover:text-zinc-300 cursor-pointer"
							>
								Cancel
							</button>
						</div>

						<input
							type="text"
							required
							bind:value={newProjectName}
							placeholder="Project name (e.g. RobotVision2027)"
							class="w-full rounded-lg border border-zinc-700 bg-zinc-900 px-3 py-2 text-xs text-zinc-100 focus:outline-none focus:border-sky-500"
						/>

						<div class="grid grid-cols-1 sm:grid-cols-2 gap-2">
							{#each workspace?.templates ?? [] as tpl (tpl.id)}
								<button
									type="button"
									onclick={() => (selectedTemplateId = tpl.id)}
									class="text-left rounded-lg border p-2.5 transition cursor-pointer {selectedTemplateId === tpl.id
										? 'border-sky-500 bg-sky-500/10'
										: 'border-zinc-800 bg-zinc-900 hover:border-zinc-700'}"
								>
									<div class="text-xs font-semibold text-zinc-100">{tpl.name}</div>
									<div class="text-[11px] text-zinc-400 mt-0.5 line-clamp-2">{tpl.description}</div>
								</button>
							{/each}
						</div>

						<div class="flex justify-end">
							<button
								type="submit"
								disabled={busy || !newProjectName.trim() || !selectedTemplateId}
								class="rounded-lg bg-sky-600 px-4 py-1.5 text-xs font-medium text-white hover:bg-sky-500 disabled:opacity-50 cursor-pointer"
							>
								{busy ? 'Creating...' : 'Create & Open'}
							</button>
						</div>
					</form>
				{/if}

				<!-- Inline Import Form -->
				{#if inlineMode === 'import'}
					<form onsubmit={importZip} class="rounded-lg border border-sky-500/30 bg-zinc-950/80 p-4 space-y-3">
						<div class="flex items-center justify-between">
							<span class="text-xs font-semibold text-zinc-100">Import Project (.zip)</span>
							<button
								type="button"
								onclick={() => (inlineMode = 'none')}
								class="text-xs text-zinc-500 hover:text-zinc-300 cursor-pointer"
							>
								Cancel
							</button>
						</div>

						<div class="grid grid-cols-1 sm:grid-cols-2 gap-3">
							<input
								type="file"
								accept=".zip,application/zip"
								required
								onchange={(e) => {
									const input = e.currentTarget as HTMLInputElement;
									importZipFile = input.files?.[0] ?? null;
								}}
								class="block w-full text-xs text-zinc-300 file:mr-2.5 file:rounded file:border-0 file:bg-zinc-800 file:px-2.5 file:py-1.5 file:text-xs file:text-zinc-200 hover:file:bg-zinc-700"
							/>
							<input
								type="text"
								bind:value={importProjectName}
								placeholder="Project name (optional)"
								class="w-full rounded-lg border border-zinc-700 bg-zinc-900 px-3 py-1.5 text-xs text-zinc-200 focus:outline-none focus:border-sky-500"
							/>
						</div>

						<div class="flex justify-end">
							<button
								type="submit"
								disabled={busy || !importZipFile}
								class="rounded-lg bg-sky-600 px-4 py-1.5 text-xs font-medium text-white hover:bg-sky-500 disabled:opacity-50 cursor-pointer"
							>
								{busy ? 'Importing...' : 'Import & Open'}
							</button>
						</div>
					</form>
				{/if}

				<!-- Projects List -->
				<div class="rounded-lg border border-zinc-800 bg-zinc-950/70 divide-y divide-zinc-800/70 max-h-64 overflow-y-auto">
					{#if (workspace?.projects?.length ?? 0) === 0}
						<div class="p-4 text-xs text-zinc-500 text-center">
							No projects yet. Click "+ New Project" or "Import .zip" to get started.
						</div>
					{:else}
						{#each workspace?.projects ?? [] as proj (proj.name)}
							<div class="flex items-center justify-between px-3.5 py-2.5 text-xs hover:bg-zinc-900/60">
								<div class="flex items-center gap-2 min-w-0">
									<span class="font-medium text-zinc-100 truncate">{proj.name}</span>
									{#if proj.isActive}
										<span class="rounded bg-sky-500/20 border border-sky-500/40 px-1.5 py-0.5 text-[10px] text-sky-300">
											Active
										</span>
									{/if}
								</div>
								<div class="flex items-center gap-1.5 shrink-0">
									<button
										type="button"
										onclick={() => exportZip(proj.name)}
										class="rounded border border-zinc-700 bg-zinc-800 px-2.5 py-1 text-[11px] text-zinc-200 hover:bg-zinc-700 cursor-pointer"
									>
										Export .zip
									</button>
									{#if !proj.isActive}
										<button
											type="button"
											onclick={() => openProject(proj.name)}
											disabled={busy}
											class="rounded bg-sky-600 px-2.5 py-1 text-[11px] font-medium text-white hover:bg-sky-500 cursor-pointer disabled:opacity-50"
										>
											Open
										</button>
									{/if}
								</div>
							</div>
						{/each}
					{/if}
				</div>

				<!-- Plugin Actions (if any) -->
				{#if groupedActions.length > 0}
					<div class="pt-3 border-t border-zinc-800 space-y-2.5">
						{#each groupedActions as [owner, actions] (owner)}
							<div class="rounded-lg border border-zinc-800 bg-zinc-950/60 p-3 space-y-2">
								<div class="text-[11px] font-semibold uppercase tracking-wider text-zinc-400">{owner}</div>
								<div class="flex flex-wrap gap-2">
									{#each actions as act (act.id)}
										<button
											type="button"
											onclick={() => onRunAction(act)}
											disabled={busy}
											class="rounded-lg border border-zinc-700 bg-zinc-800 px-3 py-1.5 text-xs text-zinc-200 hover:bg-zinc-700 cursor-pointer disabled:opacity-50"
										>
											{act.title}
										</button>
									{/each}
								</div>
							</div>
						{/each}
					</div>
				{/if}
			</div>
		</div>
	</div>
{/if}
