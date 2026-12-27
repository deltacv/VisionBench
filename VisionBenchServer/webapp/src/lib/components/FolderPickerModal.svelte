<script lang="ts">
	interface EditorFileItem {
		path: string;
		name: string;
		extension: string;
	}

	interface PickerNode {
		type: 'dir' | 'file';
		name: string;
		path: string;
		children: PickerNode[];
	}

	interface FlatRow {
		type: 'dir' | 'file';
		name: string;
		path: string;
		depth: number;
		hasChildren: boolean;
		expanded: boolean;
	}

	let {
		open,
		mode = 'dir',
		initialPath = '.',
		title = 'Select Path',
		onClose,
		onSelect
	}: {
		open: boolean;
		mode?: 'dir' | 'any';
		initialPath?: string;
		title?: string;
		onClose: () => void;
		onSelect: (path: string) => void;
	} = $props();

	let loading = $state(false);
	let error = $state<string | null>(null);
	let files = $state<EditorFileItem[]>([]);
	let expanded = $state<Record<string, boolean>>({ '.': true });
	let selectedPath = $state('.');

	$effect(() => {
		if (open) {
			selectedPath = initialPath && initialPath.trim() ? initialPath.trim() : '.';
			loadTree();
		}
	});

	async function loadTree() {
		loading = true;
		error = null;
		try {
			const res = await fetch('/api/editor/files');
			if (!res.ok) {
				error = 'Failed to load workspace tree';
				return;
			}
			const data = await res.json();
			files = data.files ?? [];
			const nextExpanded: Record<string, boolean> = { '.': true };
			if (selectedPath !== '.') {
				const parts = selectedPath.split('/').filter(Boolean);
				let acc = '';
				for (const part of parts) {
					acc = acc ? `${acc}/${part}` : part;
					nextExpanded[acc] = true;
				}
			}
			expanded = nextExpanded;
		} catch (err) {
			error = String(err);
		} finally {
			loading = false;
		}
	}

	const treeRows = $derived.by<FlatRow[]>(() => {
		const root: PickerNode = { type: 'dir', name: '.', path: '.', children: [] };
		const dirMap = new Map<string, PickerNode>([['.', root]]);

		function ensureDir(dirPath: string): PickerNode {
			const existing = dirMap.get(dirPath);
			if (existing) return existing;
			const parts = dirPath.split('/');
			const name = parts[parts.length - 1];
			const parentPath = parts.length > 1 ? parts.slice(0, -1).join('/') : '.';
			const parent = ensureDir(parentPath);
			const node: PickerNode = { type: 'dir', name, path: dirPath, children: [] };
			parent.children.push(node);
			dirMap.set(dirPath, node);
			return node;
		}

		for (const f of files) {
			const idx = f.path.lastIndexOf('/');
			const dirPath = idx >= 0 ? f.path.substring(0, idx) : '.';
			const parent = ensureDir(dirPath);
			if (mode === 'any') {
				parent.children.push({
					type: 'file',
					name: f.name,
					path: f.path,
					children: []
				});
			}
		}

		function sortNodes(nodes: PickerNode[]) {
			nodes.sort((a, b) => {
				if (a.type !== b.type) return a.type === 'dir' ? -1 : 1;
				return a.name.localeCompare(b.name);
			});
			for (const n of nodes) {
				if (n.children.length > 0) sortNodes(n.children);
			}
		}
		sortNodes(root.children);

		const rows: FlatRow[] = [];
		function flatten(node: PickerNode, depth: number) {
			const isExpanded = expanded[node.path] ?? false;
			rows.push({
				type: node.type,
				name: node.path === '.' ? '. (workspace root)' : node.name,
				path: node.path,
				depth,
				hasChildren: node.children.length > 0,
				expanded: isExpanded
			});
			if (node.type === 'dir' && isExpanded) {
				for (const child of node.children) {
					flatten(child, depth + 1);
				}
			}
		}
		flatten(root, 0);
		return rows;
	});

	function toggleExpand(path: string) {
		expanded = { ...expanded, [path]: !(expanded[path] ?? false) };
	}

	function confirmSelection() {
		onSelect(selectedPath);
		onClose();
	}
</script>

{#if open}
	<div class="fixed inset-0 z-50 flex items-center justify-center bg-black/70 backdrop-blur-xs p-4">
		<div class="w-full max-w-md rounded-xl border border-zinc-700 bg-zinc-900 shadow-2xl overflow-hidden flex flex-col max-h-[75vh]">
			<div class="flex items-center justify-between border-b border-zinc-800 px-4 py-3">
				<h3 class="text-sm font-semibold text-zinc-100">{title}</h3>
				<button
					type="button"
					onclick={onClose}
					class="text-zinc-400 hover:text-zinc-100 text-sm cursor-pointer"
				>
					✕
				</button>
			</div>

			<div class="flex-1 overflow-y-auto p-2 space-y-0.5 min-h-[220px]">
				{#if loading}
					<div class="p-4 text-xs text-zinc-500">Loading workspace folders...</div>
				{:else if error}
					<div class="p-3 text-xs text-rose-400">{error}</div>
				{:else}
					{#each treeRows as row (row.type + ':' + row.path)}
						{@const isSelected = selectedPath === row.path}
						<div
							style="padding-left: {row.depth * 14 + 8}px"
							class="flex items-center gap-1.5 rounded-md pr-2 py-1 text-xs transition {isSelected
								? 'bg-sky-500/15 text-sky-200 border border-sky-500/40'
								: 'text-zinc-300 hover:bg-zinc-800/70 border border-transparent'}"
						>
							{#if row.type === 'dir' && row.hasChildren}
								<button
									type="button"
									onclick={() => toggleExpand(row.path)}
									aria-label="Toggle folder"
									class="p-0.5 text-zinc-400 hover:text-zinc-100 cursor-pointer shrink-0"
								>
									<svg
										class="w-3.5 h-3.5 transition-transform {row.expanded ? 'rotate-90' : ''}"
										viewBox="0 0 20 20"
										fill="currentColor"
									>
										<path
											fill-rule="evenodd"
											d="M7.21 14.77a.75.75 0 01.02-1.06L11.168 10 7.23 6.29a.75.75 0 111.04-1.08l4.5 4.25a.75.75 0 010 1.08l-4.5 4.25a.75.75 0 01-1.06-.02z"
											clip-rule="evenodd"
										/>
									</svg>
								</button>
							{:else}
								<span class="w-4 shrink-0"></span>
							{/if}

							<button
								type="button"
								onclick={() => (selectedPath = row.path)}
								ondblclick={() => {
									selectedPath = row.path;
									confirmSelection();
								}}
								class="flex-1 min-w-0 flex items-center gap-1.5 text-left cursor-pointer"
							>
								{#if row.type === 'dir'}
									<svg class="w-3.5 h-3.5 text-amber-400/80 shrink-0" viewBox="0 0 20 20" fill="currentColor">
										<path d="M2 6a2 2 0 012-2h4l2 2h6a2 2 0 012 2v6a2 2 0 01-2 2H4a2 2 0 01-2-2V6z" />
									</svg>
								{:else}
									<span class="h-1.5 w-1.5 rounded-full bg-sky-400 shrink-0 mx-1"></span>
								{/if}
								<span class="truncate font-mono text-[11px]">{row.name}</span>
							</button>
						</div>
					{/each}
				{/if}
			</div>

			<div class="border-t border-zinc-800 px-4 py-2.5 bg-zinc-950/60 flex items-center justify-between gap-3">
				<span class="text-[11px] font-mono text-zinc-400 truncate" title={selectedPath}>
					{selectedPath}
				</span>
				<div class="flex items-center gap-2 shrink-0">
					<button
						type="button"
						onclick={onClose}
						class="rounded-lg border border-zinc-700 bg-zinc-800 px-3 py-1 text-xs text-zinc-300 hover:bg-zinc-700 cursor-pointer"
					>
						Cancel
					</button>
					<button
						type="button"
						onclick={confirmSelection}
						class="rounded-lg bg-sky-600 px-3.5 py-1 text-xs font-medium text-white hover:bg-sky-500 cursor-pointer"
					>
						Select
					</button>
				</div>
			</div>
		</div>
	</div>
{/if}
