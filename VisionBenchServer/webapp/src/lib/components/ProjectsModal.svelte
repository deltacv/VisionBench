<script lang="ts">
	import type { WorkspaceData } from '../types';

	interface Props {
		open: boolean;
		workspace: WorkspaceData | null;
		onClose: () => void;
		onWorkspaceUpdated: (ws: WorkspaceData) => void;
	}

	let { open, workspace, onClose, onWorkspaceUpdated }: Props = $props();

	let view = $state<'list' | 'create' | 'import'>('list');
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
			view = 'list';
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
			view = 'list';
			onClose();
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

				{#if view === 'list'}
					<!-- Action Toolbar -->
					<div class="flex flex-wrap items-center justify-between gap-2">
						<div class="flex items-center gap-2">
							<button
								type="button"
								onclick={() => {
									view = 'create';
									error = null;
								}}
								class="rounded-lg bg-sky-600 px-3 py-1.5 text-xs font-medium text-white hover:bg-sky-500 transition cursor-pointer"
							>
								+ New Project
							</button>
							<button
								type="button"
								onclick={() => {
									view = 'import';
									error = null;
								}}
								class="rounded-lg border border-zinc-700 bg-zinc-800 px-3 py-1.5 text-xs font-medium text-zinc-200 hover:bg-zinc-700 transition cursor-pointer"
							>
								Import .zip
							</button>
						</div>

						{#if workspace && !workspace.isDefault}
							<div class="flex items-center gap-2">
								<button
									type="button"
									onclick={closeProject}
									disabled={busy}
									class="rounded-lg border border-rose-800/70 bg-rose-950/40 px-2.5 py-1.5 text-[11px] font-medium text-rose-300 hover:bg-rose-900/50 cursor-pointer disabled:opacity-50"
								>
									Close
								</button>
							</div>
						{/if}
					</div>

					<!-- Projects List -->
					<div class="rounded-lg border border-zinc-800 bg-zinc-950/70 divide-y divide-zinc-800/70 max-h-72 overflow-y-auto">
						{#if (workspace?.projects?.length ?? 0) === 0}
							<div class="p-6 text-xs text-zinc-500 text-center">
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
				{:else if view === 'create'}
					<form onsubmit={createProject} class="space-y-4">
						<div class="flex items-center gap-2">
							<button
								type="button"
								onclick={() => {
									view = 'list';
									error = null;
								}}
								class="rounded-md border border-zinc-700 bg-zinc-800 px-2 py-1 text-[11px] text-zinc-300 hover:bg-zinc-700 transition cursor-pointer"
							>
								← Back
							</button>
							<h3 class="text-xs font-semibold text-zinc-100">Create New Project</h3>
						</div>

						<div class="space-y-1.5">
							<label for="new-project-name" class="block text-[11px] font-medium text-zinc-400">
								Project Name
							</label>
							<input
								id="new-project-name"
								type="text"
								required
								bind:value={newProjectName}
								placeholder="e.g. RobotVision2027"
								class="w-full rounded-lg border border-zinc-700 bg-zinc-950 px-3 py-2 text-xs text-zinc-100 placeholder:text-zinc-500 focus:outline-none focus:border-sky-500"
							/>
						</div>

						<div class="space-y-1.5">
							<span class="block text-[11px] font-medium text-zinc-400">Template</span>
							<div class="flex flex-col gap-2 max-h-56 overflow-y-auto pr-1">
								{#each workspace?.templates ?? [] as tpl (tpl.id)}
									{@const selected = selectedTemplateId === tpl.id}
									<button
										type="button"
										onclick={() => (selectedTemplateId = tpl.id)}
										class="w-full text-left rounded-lg border px-3.5 py-2.5 transition cursor-pointer flex items-start gap-3 {selected
											? 'border-sky-500 bg-sky-500/10'
											: 'border-zinc-800 bg-zinc-950/70 hover:border-zinc-700 hover:bg-zinc-900/60'}"
									>
										<span
											class="mt-0.5 h-3.5 w-3.5 rounded-full border shrink-0 flex items-center justify-center {selected
												? 'border-sky-400 bg-sky-500/20'
												: 'border-zinc-600'}"
										>
											{#if selected}
												<span class="h-1.5 w-1.5 rounded-full bg-sky-400"></span>
											{/if}
										</span>
										<div class="min-w-0">
											<div class="text-xs font-semibold text-zinc-100">{tpl.name}</div>
											<div class="text-[11px] text-zinc-400 mt-0.5">{tpl.description}</div>
										</div>
									</button>
								{/each}
							</div>
						</div>

						<div class="flex items-center justify-end gap-2 pt-2 border-t border-zinc-800">
							<button
								type="button"
								onclick={() => {
									view = 'list';
									error = null;
								}}
								class="rounded-lg border border-zinc-700 bg-zinc-800 px-3 py-1.5 text-xs text-zinc-300 hover:bg-zinc-700 transition cursor-pointer"
							>
								Cancel
							</button>
							<button
								type="submit"
								disabled={busy || !newProjectName.trim() || !selectedTemplateId}
								class="rounded-lg bg-sky-600 px-4 py-1.5 text-xs font-medium text-white hover:bg-sky-500 disabled:opacity-50 transition cursor-pointer"
							>
								{busy ? 'Creating...' : 'Create & Open'}
							</button>
						</div>
					</form>
				{:else if view === 'import'}
					<form onsubmit={importZip} class="space-y-4">
						<div class="flex items-center gap-2">
							<button
								type="button"
								onclick={() => {
									view = 'list';
									error = null;
								}}
								class="rounded-md border border-zinc-700 bg-zinc-800 px-2 py-1 text-[11px] text-zinc-300 hover:bg-zinc-700 transition cursor-pointer"
							>
								← Back
							</button>
							<h3 class="text-xs font-semibold text-zinc-100">Import Project (.zip)</h3>
						</div>

						<div class="space-y-3">
							<div class="space-y-1.5">
								<label for="import-zip-file" class="block text-[11px] font-medium text-zinc-400">
									Project Archive (.zip)
								</label>
								<input
									id="import-zip-file"
									type="file"
									accept=".zip,application/zip"
									required
									onchange={(e) => {
										const input = e.currentTarget as HTMLInputElement;
										importZipFile = input.files?.[0] ?? null;
									}}
									class="block w-full rounded-lg border border-zinc-800 bg-zinc-950 p-1.5 text-xs text-zinc-300 file:mr-2.5 file:rounded file:border-0 file:bg-zinc-800 file:px-2.5 file:py-1.5 file:text-xs file:text-zinc-200 hover:file:bg-zinc-700"
								/>
							</div>

							<div class="space-y-1.5">
								<label for="import-project-name" class="block text-[11px] font-medium text-zinc-400">
									Project Name (optional)
								</label>
								<input
									id="import-project-name"
									type="text"
									bind:value={importProjectName}
									placeholder="Leave empty to use archive name"
									class="w-full rounded-lg border border-zinc-700 bg-zinc-950 px-3 py-2 text-xs text-zinc-200 placeholder:text-zinc-500 focus:outline-none focus:border-sky-500"
								/>
							</div>
						</div>

						<div class="flex items-center justify-end gap-2 pt-2 border-t border-zinc-800">
							<button
								type="button"
								onclick={() => {
									view = 'list';
									error = null;
								}}
								class="rounded-lg border border-zinc-700 bg-zinc-800 px-3 py-1.5 text-xs text-zinc-300 hover:bg-zinc-700 transition cursor-pointer"
							>
								Cancel
							</button>
							<button
								type="submit"
								disabled={busy || !importZipFile}
								class="rounded-lg bg-sky-600 px-4 py-1.5 text-xs font-medium text-white hover:bg-sky-500 disabled:opacity-50 transition cursor-pointer"
							>
								{busy ? 'Importing...' : 'Import & Open'}
							</button>
						</div>
					</form>
				{/if}
			</div>
		</div>
	</div>
{/if}
