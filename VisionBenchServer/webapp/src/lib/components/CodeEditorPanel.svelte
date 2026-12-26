<script lang="ts">
	import { onDestroy, onMount, tick } from 'svelte';
	import type * as Monaco from 'monaco-editor';

	interface EditorFileItem {
		path: string;
		name: string;
		extension: string;
		size: number;
	}

	interface DiagnosticItem {
		file: string;
		line: number;
		column: number;
		endColumn: number;
		severity: string;
		message: string;
	}

	interface OpenTabState {
		path: string;
		name: string;
		model: Monaco.editor.ITextModel;
		savedContent: string;
		currentContent: string;
		viewState: Monaco.editor.ICodeEditorViewState | null;
	}

	interface TreeNode {
		type: 'dir' | 'file';
		name: string;
		path: string;
		children: TreeNode[];
		file?: EditorFileItem;
	}

	interface FlatTreeRow {
		type: 'dir' | 'file';
		label: string;
		path: string;
		depth: number;
		expanded: boolean;
		file?: EditorFileItem;
	}

	interface Props {
		workspaceName: string;
		requestedFile?: string | null;
		onRequestedFileHandled?: () => void;
		onTriggerBuild: () => Promise<void> | void;
	}

	let {
		workspaceName,
		requestedFile = null,
		onRequestedFileHandled,
		onTriggerBuild
	}: Props = $props();

	let files = $state<EditorFileItem[]>([]);
	let openTabs = $state<Record<string, OpenTabState>>({});
	let tabOrder = $state<string[]>([]);
	let activePath = $state<string | null>(null);
	let loadingFiles = $state(false);
	let loadingFile = $state(false);
	let saving = $state(false);
	let checking = $state(false);
	let diagnostics = $state<DiagnosticItem[]>([]);
	let errorMsg = $state<string | null>(null);
	let statusMsg = $state<string | null>(null);

	let creatingFile = $state(false);
	let newFilePath = $state('src/MyPipeline.java');
	let renamingPath = $state<string | null>(null);
	let renameValue = $state('');
	let expandedDirs = $state<Record<string, boolean>>({});
	let showFiles = $state(true);
	let showDiagnostics = $state(false);
	let lastWorkspaceName = $state<string | null>(null);

	let editorContainer: HTMLDivElement | undefined = $state();
	let monacoRef: typeof Monaco | null = null;
	let editorInstance: Monaco.editor.IStandaloneCodeEditor | null = null;
	let completionDisposable: Monaco.IDisposable | null = null;
	let diagTimer: ReturnType<typeof setTimeout> | null = null;

	const activeTab = $derived(activePath ? openTabs[activePath] ?? null : null);
	const isDirty = $derived(
		activeTab !== null && activeTab.currentContent !== activeTab.savedContent
	);
	const errorCount = $derived(diagnostics.filter((d) => d.severity === 'error').length);
	const warningCount = $derived(diagnostics.filter((d) => d.severity !== 'error').length);

	const treeRows = $derived.by<FlatTreeRow[]>(() => {
		const root: TreeNode = { type: 'dir', name: '', path: '', children: [] };

		for (const f of files) {
			const parts = f.path.split('/').filter(Boolean);
			let cur = root;
			let acc = '';
			for (let i = 0; i < parts.length; i++) {
				const part = parts[i];
				acc = acc ? `${acc}/${part}` : part;
				const isFile = i === parts.length - 1;
				if (isFile) {
					cur.children.push({ type: 'file', name: part, path: f.path, children: [], file: f });
				} else {
					let next = cur.children.find((c) => c.type === 'dir' && c.name === part);
					if (!next) {
						next = { type: 'dir', name: part, path: acc, children: [] };
						cur.children.push(next);
					}
					cur = next;
				}
			}
		}

		function compactAndSort(node: TreeNode): TreeNode {
			node.children = node.children.map((c) => (c.type === 'dir' ? compactAndSort(c) : c));
			node.children.sort((a, b) => {
				if (a.type !== b.type) return a.type === 'dir' ? -1 : 1;
				return a.name.localeCompare(b.name);
			});
			while (
				node.path !== '' &&
				node.children.length === 1 &&
				node.children[0].type === 'dir'
			) {
				const only = node.children[0];
				node = {
					type: 'dir',
					name: `${node.name}/${only.name}`,
					path: only.path,
					children: only.children
				};
			}
			return node;
		}

		const compacted = compactAndSort(root);
		const rows: FlatTreeRow[] = [];

		function flatten(node: TreeNode, depth: number) {
			for (const child of node.children) {
				if (child.type === 'dir') {
					const expanded = expandedDirs[child.path] ?? false;
					rows.push({
						type: 'dir',
						label: child.name,
						path: child.path,
						depth,
						expanded
					});
					if (expanded) {
						flatten(child, depth + 1);
					}
				} else {
					rows.push({
						type: 'file',
						label: child.name,
						path: child.path,
						depth,
						expanded: false,
						file: child.file
					});
				}
			}
		}

		flatten(compacted, 0);
		return rows;
	});

	onMount(() => {
		lastWorkspaceName = workspaceName;
		initEditor();
	});

	onDestroy(() => {
		disposeAll();
	});

	$effect(() => {
		if (lastWorkspaceName !== null && workspaceName !== lastWorkspaceName) {
			lastWorkspaceName = workspaceName;
			resetForWorkspaceChange();
		}
	});

	$effect(() => {
		if (requestedFile && files.length > 0) {
			const match =
				files.find((f) => f.path === requestedFile) ??
				files.find((f) => f.name === requestedFile || f.name === `${requestedFile}.java`);
			if (match) {
				openFile(match.path);
			}
			onRequestedFileHandled?.();
		}
	});

	function disposeAll() {
		if (diagTimer) {
			clearTimeout(diagTimer);
			diagTimer = null;
		}
		completionDisposable?.dispose();
		completionDisposable = null;
		editorInstance?.dispose();
		editorInstance = null;
		for (const tab of Object.values(openTabs)) {
			tab.model.dispose();
		}
		openTabs = {};
		tabOrder = [];
		activePath = null;
	}

	async function resetForWorkspaceChange() {
		for (const tab of Object.values(openTabs)) {
			tab.model.dispose();
		}
		openTabs = {};
		tabOrder = [];
		activePath = null;
		diagnostics = [];
		expandedDirs = {};
		editorInstance?.setModel(null);
		await loadFiles();
	}

	async function ensureMonaco(): Promise<typeof Monaco> {
		if (monacoRef) return monacoRef;

		const [monaco, editorWorkerModule] = await Promise.all([
			import('monaco-editor'),
			import('monaco-editor/editor/editor.worker?worker')
		]);

		(self as unknown as { MonacoEnvironment: unknown }).MonacoEnvironment = {
			getWorker() {
				return new editorWorkerModule.default();
			}
		};

		monacoRef = monaco;
		return monaco;
	}

	function mapCompletionKind(monaco: typeof Monaco, kind: string): Monaco.languages.CompletionItemKind {
		switch (kind) {
			case 'method':
				return monaco.languages.CompletionItemKind.Method;
			case 'field':
				return monaco.languages.CompletionItemKind.Field;
			case 'constant':
				return monaco.languages.CompletionItemKind.Constant;
			case 'class':
				return monaco.languages.CompletionItemKind.Class;
			case 'constructor':
				return monaco.languages.CompletionItemKind.Constructor;
			case 'variable':
				return monaco.languages.CompletionItemKind.Variable;
			case 'module':
				return monaco.languages.CompletionItemKind.Module;
			case 'snippet':
				return monaco.languages.CompletionItemKind.Snippet;
			case 'keyword':
				return monaco.languages.CompletionItemKind.Keyword;
			default:
				return monaco.languages.CompletionItemKind.Text;
		}
	}

	async function initEditor() {
		await tick();
		if (!editorContainer) return;

		const monaco = await ensureMonaco();
		if (!editorContainer) return;

		if (!editorInstance) {
			editorInstance = monaco.editor.create(editorContainer, {
				model: null,
				theme: 'vs-dark',
				automaticLayout: true,
				minimap: { enabled: false },
				fontSize: 13,
				tabSize: 4,
				insertSpaces: false,
				scrollBeyondLastLine: false,
				suggestOnTriggerCharacters: true,
				quickSuggestions: { other: true, comments: false, strings: false }
			});

			editorInstance.addCommand(monaco.KeyMod.CtrlCmd | monaco.KeyCode.KeyS, () => {
				saveCurrentFile(false);
			});

			editorInstance.onDidChangeModelContent(() => {
				if (!editorInstance || !activePath) return;
				const tab = openTabs[activePath];
				if (!tab) return;
				const val = tab.model.getValue();
				openTabs = {
					...openTabs,
					[activePath]: { ...tab, currentContent: val }
				};
				scheduleDiagnostics();
			});

			completionDisposable?.dispose();
			completionDisposable = monaco.languages.registerCompletionItemProvider('java', {
				triggerCharacters: ['.'],
				async provideCompletionItems(model, position) {
					const path = activePath;
					if (!path || !path.endsWith('.java')) {
						return { suggestions: [] };
					}
					const word = model.getWordUntilPosition(position);
					const range: Monaco.IRange = {
						startLineNumber: position.lineNumber,
						endLineNumber: position.lineNumber,
						startColumn: word.startColumn,
						endColumn: word.endColumn
					};

					try {
						const res = await fetch('/api/editor/complete', {
							method: 'POST',
							headers: { 'Content-Type': 'application/json' },
							body: JSON.stringify({
								path,
								content: model.getValue(),
								line: position.lineNumber,
								column: position.column
							})
						});
						if (!res.ok) return { suggestions: [] };
						const data = await res.json();
						const items = (data.items ?? []) as Array<{
							label: string;
							kind: string;
							detail: string;
							insertText: string;
							isSnippet: boolean;
							sortText: string;
							importLine?: number | null;
							importText?: string | null;
						}>;

						return {
							suggestions: items.map((it) => ({
								label: it.label,
								kind: mapCompletionKind(monaco, it.kind),
								detail: it.detail,
								insertText: it.insertText,
								insertTextRules: it.isSnippet
									? monaco.languages.CompletionItemInsertTextRule.InsertAsSnippet
									: undefined,
								sortText: it.sortText,
								range,
								additionalTextEdits:
									it.importLine && it.importText
										? [
												{
													range: {
														startLineNumber: it.importLine,
														startColumn: 1,
														endLineNumber: it.importLine,
														endColumn: 1
													},
													text: it.importText
												}
											]
										: undefined
							}))
						};
					} catch {
						return { suggestions: [] };
					}
				}
			});
		}

		await loadFiles();
	}

	function detectLanguage(path: string | null): string {
		if (!path) return 'plaintext';
		if (path.endsWith('.java')) return 'java';
		if (path.endsWith('.kt')) return 'kotlin';
		if (path.endsWith('.json')) return 'json';
		if (path.endsWith('.xml')) return 'xml';
		if (path.endsWith('.md')) return 'markdown';
		return 'plaintext';
	}

	function expandAncestors(filePath: string) {
		const parts = filePath.split('/').filter(Boolean);
		if (parts.length <= 1) return;
		const next = { ...expandedDirs };
		let acc = '';
		for (let i = 0; i < parts.length - 1; i++) {
			acc = acc ? `${acc}/${parts[i]}` : parts[i];
			next[acc] = true;
		}
		expandedDirs = next;
	}

	function toggleDir(dirPath: string) {
		expandedDirs = {
			...expandedDirs,
			[dirPath]: !(expandedDirs[dirPath] ?? false)
		};
	}

	async function loadFiles() {
		loadingFiles = true;
		errorMsg = null;
		try {
			const res = await fetch('/api/editor/files');
			if (!res.ok) {
				errorMsg = 'Failed to list workspace files';
				return;
			}
			const data = await res.json();
			files = data.files ?? [];
			if (!activePath || !files.some((f) => f.path === activePath)) {
				const firstJava = files.find((f) => f.extension === 'java') ?? files[0];
				if (firstJava) {
					await openFile(firstJava.path);
				} else {
					activePath = null;
					editorInstance?.setModel(null);
				}
			}
		} finally {
			loadingFiles = false;
		}
	}

	function switchToTab(path: string) {
		const nextTab = openTabs[path];
		if (!nextTab || !editorInstance) return;

		if (activePath && openTabs[activePath]) {
			openTabs[activePath].viewState = editorInstance.saveViewState();
		}

		activePath = path;
		expandAncestors(path);
		editorInstance.setModel(nextTab.model);
		if (nextTab.viewState) {
			editorInstance.restoreViewState(nextTab.viewState);
		}
		editorInstance.focus();

		if (path.endsWith('.java')) {
			runDiagnostics();
		} else {
			clearMarkers();
		}
	}

	async function openFile(path: string) {
		errorMsg = null;
		statusMsg = null;

		if (openTabs[path]) {
			switchToTab(path);
			return;
		}

		loadingFile = true;
		try {
			const res = await fetch(`/api/editor/file?path=${encodeURIComponent(path)}`);
			const data = await res.json().catch(() => ({}));
			if (!res.ok) {
				errorMsg = data.error ?? 'Failed to open file';
				return;
			}

			const monaco = await ensureMonaco();
			const content: string = data.content ?? '';
			const uri = monaco.Uri.parse(`inmemory://workspace/${data.path}`);
			const existingModel = monaco.editor.getModel(uri);
			const model = existingModel ?? monaco.editor.createModel(content, detectLanguage(data.path), uri);
			if (existingModel && existingModel.getValue() !== content) {
				existingModel.setValue(content);
			}

			const tab: OpenTabState = {
				path: data.path,
				name: data.path.split('/').pop() ?? data.path,
				model,
				savedContent: content,
				currentContent: content,
				viewState: null
			};

			openTabs = { ...openTabs, [data.path]: tab };
			if (!tabOrder.includes(data.path)) {
				tabOrder = [...tabOrder, data.path];
			}
			switchToTab(data.path);
		} finally {
			loadingFile = false;
		}
	}

	function closeTab(path: string) {
		const tab = openTabs[path];
		if (!tab) return;
		if (tab.currentContent !== tab.savedContent && !confirm(`Discard unsaved changes to ${tab.name}?`)) {
			return;
		}

		const nextOrder = tabOrder.filter((p) => p !== path);
		const { [path]: _removed, ...rest } = openTabs;
		openTabs = rest;
		tabOrder = nextOrder;

		if (activePath === path) {
			const fallback = nextOrder[nextOrder.length - 1] ?? null;
			if (fallback) {
				switchToTab(fallback);
			} else {
				activePath = null;
				editorInstance?.setModel(null);
				clearMarkers();
			}
		}

		tab.model.dispose();
	}

	async function saveCurrentFile(alsoBuild: boolean) {
		const tab = activeTab;
		if (!tab) return;
		saving = true;
		errorMsg = null;
		statusMsg = null;
		try {
			const res = await fetch('/api/editor/file', {
				method: 'PUT',
				headers: { 'Content-Type': 'application/json' },
				body: JSON.stringify({ path: tab.path, content: tab.currentContent })
			});
			const data = await res.json().catch(() => ({}));
			if (!res.ok) {
				errorMsg = data.error ?? 'Failed to save file';
				return;
			}
			openTabs = {
				...openTabs,
				[tab.path]: { ...tab, savedContent: tab.currentContent }
			};
			statusMsg = alsoBuild ? 'Saved & building...' : 'Saved';
			await runDiagnostics();
			if (alsoBuild) {
				await onTriggerBuild();
			}
		} finally {
			saving = false;
		}
	}

	async function createFile(e: SubmitEvent) {
		e.preventDefault();
		const target = newFilePath.trim();
		if (!target) return;
		errorMsg = null;
		const res = await fetch('/api/editor/file/create', {
			method: 'POST',
			headers: { 'Content-Type': 'application/json' },
			body: JSON.stringify({ path: target })
		});
		const data = await res.json().catch(() => ({}));
		if (!res.ok) {
			errorMsg = data.error ?? 'Failed to create file';
			return;
		}
		creatingFile = false;
		await loadFiles();
		await openFile(data.path);
	}

	async function deleteFile(path: string) {
		if (!confirm(`Delete ${path}?`)) return;
		const res = await fetch(`/api/editor/file?path=${encodeURIComponent(path)}`, {
			method: 'DELETE'
		});
		if (res.ok) {
			if (openTabs[path]) {
				openTabs[path].currentContent = openTabs[path].savedContent;
				closeTab(path);
			}
			await loadFiles();
		}
	}

	function startRename(path: string) {
		renamingPath = path;
		renameValue = path;
		errorMsg = null;
	}

	async function submitRename(e: SubmitEvent) {
		e.preventDefault();
		if (!renamingPath) return;
		const fromPath = renamingPath;
		const toPath = renameValue.trim();
		if (!toPath || toPath === fromPath) {
			renamingPath = null;
			return;
		}
		errorMsg = null;
		const res = await fetch('/api/editor/file/rename', {
			method: 'POST',
			headers: { 'Content-Type': 'application/json' },
			body: JSON.stringify({ fromPath, toPath })
		});
		const data = await res.json().catch(() => ({}));
		if (!res.ok) {
			errorMsg = data.error ?? 'Failed to rename file';
			return;
		}
		const finalTo: string = data.toPath ?? toPath;
		renamingPath = null;

		const existingTab = openTabs[fromPath];
		if (existingTab) {
			const monaco = await ensureMonaco();
			const newUri = monaco.Uri.parse(`inmemory://workspace/${finalTo}`);
			const newModel = monaco.editor.createModel(
				existingTab.currentContent,
				detectLanguage(finalTo),
				newUri
			);
			const { [fromPath]: _old, ...rest } = openTabs;
			openTabs = {
				...rest,
				[finalTo]: {
					...existingTab,
					path: finalTo,
					name: finalTo.split('/').pop() ?? finalTo,
					model: newModel
				}
			};
			tabOrder = tabOrder.map((p) => (p === fromPath ? finalTo : p));
			if (activePath === fromPath) {
				activePath = finalTo;
				editorInstance?.setModel(newModel);
			}
			existingTab.model.dispose();
		}

		await loadFiles();
		expandAncestors(finalTo);
	}

	function scheduleDiagnostics() {
		if (!activePath || !activePath.endsWith('.java')) return;
		if (diagTimer) clearTimeout(diagTimer);
		diagTimer = setTimeout(() => {
			runDiagnostics();
		}, 750);
	}

	function clearMarkers() {
		diagnostics = [];
		if (monacoRef && editorInstance?.getModel()) {
			monacoRef.editor.setModelMarkers(editorInstance.getModel()!, 'ecj', []);
		}
	}

	async function runDiagnostics() {
		const tab = activeTab;
		if (!tab || !tab.path.endsWith('.java')) {
			clearMarkers();
			return;
		}
		checking = true;
		try {
			const res = await fetch('/api/editor/diagnostics', {
				method: 'POST',
				headers: { 'Content-Type': 'application/json' },
				body: JSON.stringify({
					path: tab.path,
					content: tab.currentContent
				})
			});
			if (!res.ok) return;
			const data = await res.json();
			const list = (data.diagnostics ?? []) as DiagnosticItem[];
			diagnostics = list;

			if (monacoRef && tab.model) {
				const markers: Monaco.editor.IMarkerData[] = list
					.filter((d) => !d.file || d.file === tab.path)
					.map((d) => ({
						severity:
							d.severity === 'error'
								? monacoRef!.MarkerSeverity.Error
								: d.severity === 'warning'
									? monacoRef!.MarkerSeverity.Warning
									: monacoRef!.MarkerSeverity.Info,
						message: d.message,
						startLineNumber: d.line,
						startColumn: d.column,
						endLineNumber: d.line,
						endColumn: Math.max(d.column + 1, d.endColumn)
					}));
				monacoRef.editor.setModelMarkers(tab.model, 'ecj', markers);
			}
		} finally {
			checking = false;
		}
	}

	function jumpToDiagnostic(d: DiagnosticItem) {
		if (d.file && d.file !== activePath) {
			openFile(d.file).then(() => {
				editorInstance?.revealLineInCenter(d.line);
				editorInstance?.setPosition({ lineNumber: d.line, column: d.column });
				editorInstance?.focus();
			});
		} else {
			editorInstance?.revealLineInCenter(d.line);
			editorInstance?.setPosition({ lineNumber: d.line, column: d.column });
			editorInstance?.focus();
		}
	}
</script>

<div class="flex flex-col rounded-xl border border-zinc-800 bg-zinc-900 overflow-hidden shadow-lg h-full min-h-[70vh]">
	<!-- Top Toolbar -->
	<div class="flex flex-wrap items-center justify-between gap-2 border-b border-zinc-800 px-3 py-1.5 bg-zinc-950/70">
		<div class="flex items-center gap-2 min-w-0">
			<button
				type="button"
				onclick={() => (showFiles = !showFiles)}
				class="rounded-md border px-2 py-1 text-[11px] font-medium transition cursor-pointer {showFiles
					? 'border-sky-700/70 bg-sky-950/50 text-sky-300'
					: 'border-zinc-700 bg-zinc-800 text-zinc-300 hover:bg-zinc-700'}"
				title="Toggle file explorer"
			>
				Files
			</button>
			{#if statusMsg}
				<span class="text-[11px] text-emerald-400">{statusMsg}</span>
			{/if}
			{#if errorMsg}
				<span class="text-[11px] text-rose-400">{errorMsg}</span>
			{/if}
		</div>

		<div class="flex items-center gap-1.5">
			<button
				type="button"
				onclick={runDiagnostics}
				disabled={checking || !activePath?.endsWith('.java')}
				class="rounded-md border border-zinc-700 bg-zinc-800 px-2.5 py-1 text-xs text-zinc-200 hover:bg-zinc-700 disabled:opacity-40 cursor-pointer"
			>
				{checking ? 'Checking...' : 'Check'}
			</button>
			<button
				type="button"
				onclick={() => saveCurrentFile(false)}
				disabled={saving || !activePath || !isDirty}
				class="rounded-md border border-zinc-700 bg-zinc-800 px-2.5 py-1 text-xs text-zinc-200 hover:bg-zinc-700 disabled:opacity-40 cursor-pointer"
			>
				Save
			</button>
			<button
				type="button"
				onclick={() => saveCurrentFile(true)}
				disabled={saving || !activePath}
				class="rounded-md bg-sky-600 px-3 py-1 text-xs font-medium text-white hover:bg-sky-500 disabled:opacity-40 cursor-pointer"
			>
				Save &amp; Build
			</button>
		</div>
	</div>

	<!-- Main Split -->
	<div class="flex-1 flex min-h-0">
		{#if showFiles}
		<!-- File Explorer -->
		<aside class="w-52 shrink-0 border-r border-zinc-800 bg-zinc-950/60 flex flex-col min-h-0">
			<div class="flex items-center justify-between px-3 py-2 border-b border-zinc-800/80">
				<span class="text-[11px] font-semibold uppercase tracking-wider text-zinc-400">Files</span>
				<button
					type="button"
					onclick={() => (creatingFile = !creatingFile)}
					class="rounded border border-sky-700/70 bg-sky-950/60 px-2 py-0.5 text-[11px] font-medium text-sky-300 hover:bg-sky-900/70 cursor-pointer"
				>
					+ New
				</button>
			</div>

			{#if creatingFile}
				<form onsubmit={createFile} class="p-2 border-b border-zinc-800 space-y-1.5 bg-zinc-900/70">
					<input
						type="text"
						bind:value={newFilePath}
						placeholder="src/MyPipeline.java"
						class="w-full rounded border border-zinc-700 bg-zinc-950 px-2 py-1 text-xs font-mono text-zinc-100 focus:outline-none focus:border-sky-500"
					/>
					<div class="flex justify-end gap-1.5">
						<button
							type="button"
							onclick={() => (creatingFile = false)}
							class="text-[11px] text-zinc-400 hover:text-zinc-200 px-2 py-0.5 cursor-pointer"
						>
							Cancel
						</button>
						<button
							type="submit"
							class="rounded bg-sky-600 px-2.5 py-0.5 text-[11px] font-medium text-white hover:bg-sky-500 cursor-pointer"
						>
							Create
						</button>
					</div>
				</form>
			{/if}

			<div class="flex-1 overflow-y-auto p-1.5 space-y-0.5">
				{#if loadingFiles}
					<div class="p-3 text-xs text-zinc-500">Loading files...</div>
				{:else if treeRows.length === 0}
					<div class="p-3 text-xs text-zinc-500">No editable files in this workspace.</div>
				{:else}
					{#each treeRows as row (row.type + ':' + row.path)}
						{#if row.type === 'dir'}
							<button
								type="button"
								onclick={() => toggleDir(row.path)}
								style="padding-left: {row.depth * 12 + 8}px"
								class="w-full flex items-center gap-1.5 rounded-md pr-2 py-1 text-left text-xs text-zinc-300 hover:bg-zinc-800/70 transition cursor-pointer"
								title={row.path}
							>
								<span class="text-[10px] text-zinc-500 w-3 shrink-0 text-center">
									{row.expanded ? '▾' : '▸'}
								</span>
								<svg class="w-3.5 h-3.5 text-amber-400/80 shrink-0" viewBox="0 0 20 20" fill="currentColor">
									<path d="M2 6a2 2 0 012-2h4l2 2h6a2 2 0 012 2v6a2 2 0 01-2 2H4a2 2 0 01-2-2V6z" />
								</svg>
								<span class="truncate font-mono text-[11px] text-zinc-200">{row.label}</span>
							</button>
						{:else}
							{@const isActive = row.path === activePath}
							{#if renamingPath === row.path}
								<form onsubmit={submitRename} class="px-1.5 py-1 flex items-center gap-1">
									<input
										type="text"
										bind:value={renameValue}
										class="flex-1 min-w-0 rounded border border-sky-500 bg-zinc-950 px-1.5 py-0.5 text-[11px] font-mono text-zinc-100 focus:outline-none"
									/>
									<button
										type="submit"
										class="rounded bg-sky-600 px-1.5 py-0.5 text-[10px] text-white cursor-pointer"
									>
										OK
									</button>
									<button
										type="button"
										onclick={() => (renamingPath = null)}
										class="text-[10px] text-zinc-400 hover:text-zinc-200 px-1 cursor-pointer"
									>
										✕
									</button>
								</form>
							{:else}
								<div
									style="padding-left: {row.depth * 12 + 20}px"
									class="group flex items-center justify-between rounded-md pr-1.5 py-1 text-xs transition {isActive
										? 'bg-sky-500/15 text-sky-200 border border-sky-500/30'
										: 'text-zinc-300 hover:bg-zinc-800/70 border border-transparent'}"
								>
									<button
										type="button"
										onclick={() => openFile(row.path)}
										class="flex-1 min-w-0 flex items-center gap-1.5 text-left cursor-pointer"
										title={row.path}
									>
										<span
											class="h-1.5 w-1.5 rounded-full shrink-0 {row.file?.extension === 'java'
												? 'bg-sky-400'
												: 'bg-zinc-500'}"
										></span>
										<span class="truncate font-mono text-[11px]">{row.label}</span>
									</button>
									<button
										type="button"
										onclick={() => startRename(row.path)}
										title="Rename / move file"
										class="opacity-0 group-hover:opacity-100 text-zinc-500 hover:text-sky-300 px-1 text-[11px] cursor-pointer"
									>
										✎
									</button>
									<button
										type="button"
										onclick={() => deleteFile(row.path)}
										title="Delete file"
										class="opacity-0 group-hover:opacity-100 text-zinc-500 hover:text-rose-400 px-1 text-[11px] cursor-pointer"
									>
										✕
									</button>
								</div>
							{/if}
						{/if}
					{/each}
				{/if}
			</div>
		</aside>
		{/if}

		<!-- Tabs + Editor + Diagnostics -->
		<div class="flex-1 flex flex-col min-w-0 min-h-0">
			<!-- Open Tabs Bar -->
			{#if tabOrder.length > 0}
				<div class="flex items-center overflow-x-auto border-b border-zinc-800 bg-zinc-950/80">
					{#each tabOrder as path (path)}
						{@const tab = openTabs[path]}
						{#if tab}
							{@const isTabActive = path === activePath}
							{@const tabDirty = tab.currentContent !== tab.savedContent}
							<div
								class="group flex items-center gap-1.5 border-r border-zinc-800/80 px-3 py-1.5 text-xs shrink-0 transition {isTabActive
									? 'bg-[#1e1e1e] text-zinc-100 border-t-2 border-t-sky-500'
									: 'text-zinc-400 hover:bg-zinc-900 hover:text-zinc-200 border-t-2 border-t-transparent'}"
							>
								<button
									type="button"
									onclick={() => switchToTab(path)}
									class="font-mono text-[11px] cursor-pointer flex items-center gap-1.5"
									title={path}
								>
									<span>{tab.name}</span>
									{#if tabDirty}
										<span class="h-1.5 w-1.5 rounded-full bg-amber-400" title="Unsaved changes"></span>
									{/if}
								</button>
								<button
									type="button"
									onclick={() => closeTab(path)}
									title="Close tab"
									class="text-zinc-500 hover:text-zinc-200 text-[11px] px-0.5 cursor-pointer"
								>
									×
								</button>
							</div>
						{/if}
					{/each}
				</div>
			{/if}

			<div class="flex-1 relative min-h-0 bg-[#1e1e1e]">
				{#if loadingFile}
					<div class="absolute inset-0 z-10 flex items-center justify-center bg-zinc-950/60 text-xs text-zinc-400">
						Loading file...
					</div>
				{/if}
				{#if !activePath && !loadingFile}
					<div class="absolute inset-0 flex items-center justify-center text-xs text-zinc-500">
						Select or create a file to start editing.
					</div>
				{/if}
				<div bind:this={editorContainer} class="w-full h-full"></div>
			</div>

			<!-- Diagnostics Footer -->
			<div class="border-t border-zinc-800 bg-zinc-950">
				<button
					type="button"
					onclick={() => diagnostics.length > 0 && (showDiagnostics = !showDiagnostics)}
					class="w-full flex items-center justify-between px-3 py-1 text-[11px] font-mono text-left {diagnostics.length > 0
						? 'hover:bg-zinc-900 cursor-pointer'
						: 'cursor-default'}"
				>
					{#if diagnostics.length === 0}
						<span class="text-emerald-400">ECJ: 0 problems</span>
					{:else}
						<span class={errorCount > 0 ? 'text-rose-400' : 'text-amber-300'}>
							ECJ: {errorCount} {errorCount === 1 ? 'error' : 'errors'}, {warningCount} {warningCount === 1 ? 'warning' : 'warnings'}
						</span>
						<span class="text-zinc-500 text-[10px]">
							{showDiagnostics ? '▾ Hide' : '▸ Show'}
						</span>
					{/if}
				</button>

				{#if showDiagnostics && diagnostics.length > 0}
					<div class="border-t border-zinc-800/70 px-2 py-1 max-h-28 overflow-y-auto space-y-0.5">
						{#each diagnostics as d}
							<button
								type="button"
								onclick={() => jumpToDiagnostic(d)}
								class="w-full text-left flex items-start gap-2 rounded px-1.5 py-0.5 text-[11px] font-mono hover:bg-zinc-900 cursor-pointer {d.severity === 'error'
									? 'text-rose-300'
									: 'text-amber-300'}"
							>
								<span class="shrink-0 uppercase text-[10px] font-semibold">[{d.severity}]</span>
								<span class="shrink-0 text-zinc-400">{d.file || activePath}:{d.line}:{d.column}</span>
								<span class="truncate">{d.message}</span>
							</button>
						{/each}
					</div>
				{/if}
			</div>
		</div>
	</div>
</div>
