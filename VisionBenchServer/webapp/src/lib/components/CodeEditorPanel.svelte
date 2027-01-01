<script lang="ts">
	import { onDestroy, onMount, tick } from 'svelte';
	import type * as Monaco from 'monaco-editor';
	import WorkspaceConfigEditor from './WorkspaceConfigEditor.svelte';
	import HostedCanvasEditor from './HostedCanvasEditor.svelte';
	import InitializingIndicator from './InitializingIndicator.svelte';
	import { showToast } from '../toast.svelte';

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

	interface DirSegment {
		label: string;
		path: string;
	}

	interface TreeNode {
		type: 'dir' | 'file';
		name: string;
		path: string;
		segments: DirSegment[];
		children: TreeNode[];
		file?: EditorFileItem;
	}

	interface FlatTreeRow {
		type: 'dir' | 'file';
		label: string;
		path: string;
		segments: DirSegment[];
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

	let creatingFile = $state(false);
	let newFileDir = $state('');
	let newFileName = $state('MyPipeline.java');
	let renamingPath = $state<string | null>(null);
	let renameValue = $state('');
	let expandedDirs = $state<Record<string, boolean>>({});
	let showFiles = $state(true);
	let fileSidebarWidth = $state(220);
	let resizingSidebar = $state(false);
	let showDiagnostics = $state(false);
	let diagnosticsHeight = $state(140);
	let resizingDiagnostics = $state(false);
	let collapsedDiagNodes = $state<Record<string, boolean>>({});
	let contextMenu = $state<{ x: number; y: number; type: 'dir' | 'file'; path: string } | null>(null);
	let draggedFilePath = $state<string | null>(null);
	let dragOverDir = $state<string | null>(null);
	let pendingConfirm = $state<{
		title: string;
		message: string;
		confirmLabel: string;
		destructive?: boolean;
		onConfirm: () => Promise<void> | void;
		secondaryLabel?: string;
		onSecondary?: () => Promise<void> | void;
	} | null>(null);
	let confirmBusy = $state(false);
	let lastWorkspaceName = $state<string | null>(null);

	let editorContainer: HTMLDivElement | undefined = $state();
	let monacoRef: typeof Monaco | null = null;
	let editorInstance: Monaco.editor.IStandaloneCodeEditor | null = null;
	let completionDisposable: Monaco.IDisposable | null = null;
	let codeActionDisposable: Monaco.IDisposable | null = null;
	let diagTimer: ReturnType<typeof setTimeout> | null = null;

	const activeTab = $derived(activePath ? openTabs[activePath] ?? null : null);
	interface FileHandlerInfo {
		id: string;
		label: string;
		extensions: string[];
	}

	let fileHandlers = $state<FileHandlerInfo[]>([]);
	let interactiveViewByPath = $state<Record<string, 'ui' | 'json'>>({});
	let hostedEditorPath = $state<string | null>(null);
	let hostedEditorBasePath = $state<string | null>(null);
	let hostedDirtyByPath = $state<Record<string, boolean>>({});
	let loadingHostedEditor = $state(false);
	let hostedOpenToken = 0;

	function findFileHandler(path: string | null): FileHandlerInfo | null {
		if (!path) return null;
		const dot = path.lastIndexOf('.');
		if (dot < 0) return null;
		const ext = path.slice(dot + 1).toLowerCase();
		return fileHandlers.find((h) => h.extensions.includes(ext)) ?? null;
	}

	function isTabDirty(path: string): boolean {
		const tab = openTabs[path];
		if (tab && tab.currentContent !== tab.savedContent) return true;
		return Boolean(hostedDirtyByPath[path]);
	}

	const isDirty = $derived(activePath !== null && isTabDirty(activePath));
	const dirtyPaths = $derived(tabOrder.filter((p) => isTabDirty(p)));

	const isWorkspaceConfigActive = $derived(
		activePath === 'eocvsim_workspace.json' || Boolean(activePath?.endsWith('/eocvsim_workspace.json'))
	);
	const activeFileHandler = $derived(findFileHandler(activePath));
	const hasInteractiveView = $derived(isWorkspaceConfigActive || activeFileHandler !== null);
	const activeInteractiveMode = $derived(
		activePath ? (interactiveViewByPath[activePath] ?? 'ui') : 'ui'
	);

	function updateWorkspaceConfigContent(nextJson: string) {
		const tab = activeTab;
		if (!tab) return;
		if (tab.model.getValue() !== nextJson) {
			tab.model.setValue(nextJson);
		}
	}

	$effect(() => {
		const path = activePath;
		const handler = activeFileHandler;
		const mode = activeInteractiveMode;
		if (!path || !handler || mode !== 'ui') return;
		if (hostedEditorPath !== path || !hostedEditorBasePath) {
			openHostedEditor(path);
		}
	});
	const errorCount = $derived(diagnostics.filter((d) => d.severity === 'error').length);
	const warningCount = $derived(diagnostics.filter((d) => d.severity !== 'error').length);

	interface DiagnosticFileGroup {
		file: string;
		fileName: string;
		dirLabel: string;
		errors: DiagnosticItem[];
		warnings: DiagnosticItem[];
	}

	const groupedDiagnostics = $derived.by<DiagnosticFileGroup[]>(() => {
		const map = new Map<string, { errors: DiagnosticItem[]; warnings: DiagnosticItem[] }>();
		for (const d of diagnostics) {
			const fileKey = d.file || activePath || 'Unknown';
			let entry = map.get(fileKey);
			if (!entry) {
				entry = { errors: [], warnings: [] };
				map.set(fileKey, entry);
			}
			if (d.severity === 'error') {
				entry.errors.push(d);
			} else {
				entry.warnings.push(d);
			}
		}

		return Array.from(map.entries())
			.map(([file, entry]) => {
				const lastSlash = file.lastIndexOf('/');
				const fileName = lastSlash >= 0 ? file.slice(lastSlash + 1) : file;
				const dirLabel = lastSlash >= 0 ? file.slice(0, lastSlash) : '';
				return {
					file,
					fileName,
					dirLabel,
					errors: entry.errors,
					warnings: entry.warnings
				};
			})
			.sort((a, b) => {
				if (a.file === activePath) return -1;
				if (b.file === activePath) return 1;
				return b.errors.length - a.errors.length || a.file.localeCompare(b.file);
			});
	});

	function toggleDiagNode(key: string) {
		collapsedDiagNodes = {
			...collapsedDiagNodes,
			[key]: !collapsedDiagNodes[key]
		};
	}

	const treeRows = $derived.by<FlatTreeRow[]>(() => {
		const root: TreeNode = { type: 'dir', name: '', path: '', segments: [], children: [] };

		for (const f of files) {
			const parts = f.path.split('/').filter(Boolean);
			let cur = root;
			let acc = '';
			for (let i = 0; i < parts.length; i++) {
				const part = parts[i];
				acc = acc ? `${acc}/${part}` : part;
				const isFile = i === parts.length - 1;
				if (isFile) {
					cur.children.push({ type: 'file', name: part, path: f.path, segments: [], children: [], file: f });
				} else {
					let next = cur.children.find((c) => c.type === 'dir' && c.name === part);
					if (!next) {
						next = { type: 'dir', name: part, path: acc, segments: [{ label: part, path: acc }], children: [] };
						cur.children.push(next);
					}
					cur = next;
				}
			}
		}

		const currentSidebarWidth = fileSidebarWidth;

		function compactAndSort(node: TreeNode, depth: number): TreeNode {
			node.children = node.children.map((c) => (c.type === 'dir' ? compactAndSort(c, depth + 1) : c));
			node.children.sort((a, b) => {
				if (a.type !== b.type) return a.type === 'dir' ? -1 : 1;
				return a.name.localeCompare(b.name);
			});
			const availablePx = currentSidebarWidth - (depth * 12 + 64);
			const maxCompactChars = Math.max(8, Math.floor(availablePx / 7.4));
			while (
				node.path !== '' &&
				node.children.length === 1 &&
				node.children[0].type === 'dir' &&
				node.name.length + 3 + node.children[0].name.length <= maxCompactChars
			) {
				const only = node.children[0];
				node = {
					type: 'dir',
					name: `${node.name}/${only.name}`,
					path: only.path,
					segments: [...node.segments, ...only.segments],
					children: only.children
				};
			}
			return node;
		}

		const compacted = compactAndSort(root, 0);
		const rows: FlatTreeRow[] = [];

		function flatten(node: TreeNode, depth: number) {
			for (const child of node.children) {
				if (child.type === 'dir') {
					const expanded = expandedDirs[child.path] ?? false;
					rows.push({
						type: 'dir',
						label: child.name,
						path: child.path,
						segments: child.segments,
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
						segments: [],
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

	function handleHostedDirtyEvent(ev: Event) {
		const detail = (ev as CustomEvent<{ path?: string; dirty?: boolean }>).detail;
		if (!detail?.path) return;
		hostedDirtyByPath = {
			...hostedDirtyByPath,
			[detail.path]: Boolean(detail.dirty)
		};
	}

	function handleBeforeUnload(ev: BeforeUnloadEvent) {
		if (dirtyPaths.length > 0) {
			ev.preventDefault();
			ev.returnValue = '';
		}
	}

	let hostedSessionError = $state<string | null>(null);
	let hostedReopenAttempts = 0;

	async function handleServerReconnected() {
		await Promise.all([loadFiles(), loadFileHandlers()]);
		const currentPath = activePath;
		if (
			currentPath &&
			!isWorkspaceConfigActive &&
			activeFileHandler &&
			activeInteractiveMode === 'ui'
		) {
			hostedReopenAttempts = 0;
			hostedSessionError = null;
			hostedEditorBasePath = null;
			await openHostedEditor(currentPath);
		}
	}

	function handleHostedSessionLost() {
		const currentPath = activePath;
		if (
			!currentPath ||
			isWorkspaceConfigActive ||
			!activeFileHandler ||
			activeInteractiveMode !== 'ui'
		) {
			return;
		}
		if (hostedReopenAttempts < 2) {
			hostedReopenAttempts++;
			hostedEditorBasePath = null;
			openHostedEditor(currentPath);
		} else {
			hostedEditorBasePath = null;
			hostedSessionError = `${activeFileHandler.label} stopped unexpectedly.`;
		}
	}

	function retryHostedEditor() {
		const currentPath = activePath;
		if (!currentPath) return;
		hostedReopenAttempts = 0;
		hostedSessionError = null;
		openHostedEditor(currentPath);
	}

	onMount(() => {
		lastWorkspaceName = workspaceName;
		initEditor();
		window.addEventListener('visionbench:fileEditorDirty', handleHostedDirtyEvent);
		window.addEventListener('visionbench:serverReconnected', handleServerReconnected);
		window.addEventListener('beforeunload', handleBeforeUnload);
		return () => {
			window.removeEventListener('visionbench:fileEditorDirty', handleHostedDirtyEvent);
			window.removeEventListener('visionbench:serverReconnected', handleServerReconnected);
			window.removeEventListener('beforeunload', handleBeforeUnload);
		};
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
		if (hostedEditorPath) {
			closeHostedEditor(hostedEditorPath);
		}
		completionDisposable?.dispose();
		completionDisposable = null;
		codeActionDisposable?.dispose();
		codeActionDisposable = null;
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
				fontFamily: "'JetBrains Mono Variable', 'JetBrains Mono', Consolas, monospace",
				fontLigatures: true,
				fontSize: 13,
				tabSize: 4,
				insertSpaces: false,
				scrollBeyondLastLine: false,
				suggestOnTriggerCharacters: true,
				quickSuggestions: { other: true, comments: false, strings: false }
			});

			editorInstance.addCommand(monaco.KeyMod.CtrlCmd | monaco.KeyCode.KeyS, () => {
				saveCurrentFile();
			});
			editorInstance.addCommand(
				monaco.KeyMod.CtrlCmd | monaco.KeyMod.Shift | monaco.KeyCode.KeyS,
				() => {
					saveAllFiles();
				}
			);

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

			codeActionDisposable?.dispose();
			codeActionDisposable = monaco.languages.registerCodeActionProvider('java', {
				async provideCodeActions(model, _range, context) {
					const actions: Monaco.languages.CodeAction[] = [];
					const allMarkers = monaco.editor.getModelMarkers({ resource: model.uri, owner: 'ecj' });
					const unusedMarkers = allMarkers.filter((m) =>
						/^The import .+ is never used$/.test(m.message)
					);

					for (const marker of context.markers) {
						if (/^The import .+ is never used$/.test(marker.message)) {
							const line = marker.startLineNumber;
							const endLine = line < model.getLineCount() ? line + 1 : line;
							const endCol = line < model.getLineCount() ? 1 : model.getLineMaxColumn(line);
							actions.push({
								title: 'Remove unused import',
								kind: 'quickfix',
								diagnostics: [marker],
								isPreferred: true,
								edit: {
									edits: [
										{
											resource: model.uri,
											textEdit: {
												range: {
													startLineNumber: line,
													startColumn: 1,
													endLineNumber: endLine,
													endColumn: endCol
												},
												text: ''
											},
											versionId: model.getVersionId()
										}
									]
								}
							});

							if (unusedMarkers.length > 1) {
								const uniqueLines = Array.from(
									new Set(unusedMarkers.map((m) => m.startLineNumber))
								).sort((a, b) => b - a);
								actions.push({
									title: `Remove all unused imports (${uniqueLines.length})`,
									kind: 'quickfix',
									diagnostics: unusedMarkers,
									edit: {
										edits: uniqueLines.map((ln) => ({
											resource: model.uri,
											textEdit: {
												range: {
													startLineNumber: ln,
													startColumn: 1,
													endLineNumber: ln < model.getLineCount() ? ln + 1 : ln,
													endColumn: ln < model.getLineCount() ? 1 : model.getLineMaxColumn(ln)
												},
												text: ''
											},
											versionId: model.getVersionId()
										}))
									}
								});
							}
						}

						const unresolvedMatch = marker.message.match(/^([A-Za-z_][A-Za-z0-9_]*) cannot be resolved to a type$/);
						if (unresolvedMatch) {
							const typeName = unresolvedMatch[1];
							try {
								const res = await fetch(`/api/editor/resolve-type?name=${encodeURIComponent(typeName)}`);
								if (res.ok) {
									const data = await res.json();
									const candidates = (data.candidates ?? []) as string[];
									const insertLine = findImportInsertLine(model);
									for (const fqn of candidates.slice(0, 8)) {
										actions.push({
											title: `Import '${fqn}'`,
											kind: 'quickfix',
											diagnostics: [marker],
											isPreferred: candidates.length === 1,
											edit: {
												edits: [
													{
														resource: model.uri,
														textEdit: {
															range: {
																startLineNumber: insertLine,
																startColumn: 1,
																endLineNumber: insertLine,
																endColumn: 1
															},
															text: `import ${fqn};\n`
														},
														versionId: model.getVersionId()
													}
												]
											}
										});
									}
								}
							} catch {
								// Ignore transient resolution errors
							}
						}
					}

					return { actions, dispose: () => {} };
				}
			});
		}

		await loadFiles();
	}

	function findImportInsertLine(model: Monaco.editor.ITextModel): number {
		let lastImportLine = 0;
		let packageLine = 0;
		const total = Math.min(model.getLineCount(), 120);
		for (let i = 1; i <= total; i++) {
			const trimmed = model.getLineContent(i).trim();
			if (trimmed.startsWith('package ')) packageLine = i;
			if (trimmed.startsWith('import ')) lastImportLine = i;
		}
		if (lastImportLine > 0) return lastImportLine + 1;
		if (packageLine > 0) return packageLine + 1;
		return 1;
	}

	function detectLanguage(path: string | null): string {
		if (!path) return 'plaintext';
		if (path.endsWith('.java')) return 'java';
		if (path.endsWith('.kt')) return 'kotlin';
		if (path.endsWith('.json') || path.endsWith('.paperproj')) return 'json';
		if (path.endsWith('.xml')) return 'xml';
		if (path.endsWith('.md')) return 'markdown';
		return 'plaintext';
	}

	async function loadFileHandlers() {
		try {
			const res = await fetch('/api/editor/file-handlers');
			if (res.ok) {
				const data = await res.json();
				fileHandlers = data.handlers ?? [];
			}
		} catch {
			// Ignore transient errors
		}
	}

	async function openHostedEditor(path: string) {
		const token = ++hostedOpenToken;
		loadingHostedEditor = true;
		hostedSessionError = null;
		try {
			const res = await fetch('/api/editor/file-handlers/open', {
				method: 'POST',
				headers: { 'Content-Type': 'application/json' },
				body: JSON.stringify({ path })
			});
			const data = await res.json().catch(() => ({}));
			if (token !== hostedOpenToken || activePath !== path) return;
			if (!res.ok || !data.basePath) {
				showToast(data.error ?? `Failed to open ${path}`, 'error');
				interactiveViewByPath = { ...interactiveViewByPath, [path]: 'json' };
				return;
			}
			hostedEditorPath = path;
			hostedEditorBasePath = data.basePath;
			if (typeof data.dirty === 'boolean') {
				hostedDirtyByPath = { ...hostedDirtyByPath, [path]: data.dirty };
			}
		} catch (err) {
			if (token === hostedOpenToken) {
				showToast(String(err), 'error');
			}
		} finally {
			if (token === hostedOpenToken) {
				loadingHostedEditor = false;
			}
		}
	}

	async function closeHostedEditor(path: string) {
		if (hostedEditorPath === path) {
			hostedEditorPath = null;
			hostedEditorBasePath = null;
		}
		await fetch('/api/editor/file-handlers/close', {
			method: 'POST',
			headers: { 'Content-Type': 'application/json' },
			body: JSON.stringify({ path }),
			keepalive: true
		}).catch(() => {});
	}

	async function applyInteractiveViewMode(path: string, nextMode: 'ui' | 'json') {
		interactiveViewByPath = { ...interactiveViewByPath, [path]: nextMode };
		const tab = openTabs[path];
		if (nextMode === 'json' && findFileHandler(path) && tab) {
			const res = await fetch(`/api/editor/file?path=${encodeURIComponent(path)}`);
			if (res.ok) {
				const data = await res.json().catch(() => null);
				if (data && typeof data.content === 'string' && tab.model.getValue() !== data.content) {
					tab.model.setValue(data.content);
					openTabs = {
						...openTabs,
						[path]: {
							...tab,
							savedContent: data.content,
							currentContent: data.content
						}
					};
				}
			}
		}
	}

	async function toggleInteractiveView() {
		if (!activePath) return;
		const path = activePath;
		const tab = activeTab;
		const nextMode: 'ui' | 'json' = activeInteractiveMode === 'ui' ? 'json' : 'ui';

		if (nextMode === 'json' && activeFileHandler && (await checkHostedDirty(path))) {
			promptUnsavedHostedSwitch(path, () => applyInteractiveViewMode(path, 'json'));
			return;
		}

		if (nextMode === 'ui' && activeFileHandler && tab && tab.currentContent !== tab.savedContent) {
			pendingConfirm = {
				title: 'Unsaved Changes',
				message: `"${tab.name}" has unsaved text changes. Save or discard before switching to Interactive View?`,
				confirmLabel: 'Save & Switch',
				secondaryLabel: 'Discard Changes',
				onConfirm: async () => {
					const ok = await saveFileTab(tab);
					if (!ok) return;
					await applyInteractiveViewMode(path, 'ui');
				},
				onSecondary: async () => {
					tab.model.setValue(tab.savedContent);
					openTabs = {
						...openTabs,
						[path]: { ...tab, currentContent: tab.savedContent }
					};
					await applyInteractiveViewMode(path, 'ui');
				}
			};
			return;
		}

		await applyInteractiveViewMode(path, nextMode);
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

	function startSidebarResize(e: MouseEvent) {
		e.preventDefault();
		const startX = e.clientX;
		const startWidth = fileSidebarWidth;
		resizingSidebar = true;

		function onMove(ev: MouseEvent) {
			const next = startWidth + (ev.clientX - startX);
			fileSidebarWidth = Math.max(150, Math.min(480, next));
		}

		function onUp() {
			resizingSidebar = false;
			window.removeEventListener('mousemove', onMove);
			window.removeEventListener('mouseup', onUp);
		}

		window.addEventListener('mousemove', onMove);
		window.addEventListener('mouseup', onUp);
	}

	function startDiagnosticsResize(e: MouseEvent) {
		e.preventDefault();
		const startY = e.clientY;
		const startHeight = diagnosticsHeight;
		resizingDiagnostics = true;

		function onMove(ev: MouseEvent) {
			const next = startHeight + (startY - ev.clientY);
			diagnosticsHeight = Math.max(72, Math.min(420, next));
		}

		function onUp() {
			resizingDiagnostics = false;
			window.removeEventListener('mousemove', onMove);
			window.removeEventListener('mouseup', onUp);
		}

		window.addEventListener('mousemove', onMove);
		window.addEventListener('mouseup', onUp);
	}

	function withContextPath(fn: (path: string) => void) {
		const target = contextMenu?.path;
		contextMenu = null;
		if (target) fn(target);
	}

	function openContextMenu(e: MouseEvent, type: 'dir' | 'file', path: string) {
		e.preventDefault();
		const maxX = typeof window !== 'undefined' ? window.innerWidth - 190 : e.clientX;
		const maxY = typeof window !== 'undefined' ? window.innerHeight - 160 : e.clientY;
		contextMenu = {
			x: Math.max(8, Math.min(e.clientX, maxX)),
			y: Math.max(8, Math.min(e.clientY, maxY)),
			type,
			path
		};
	}

	async function loadFiles() {
		loadingFiles = true;
		try {
			await loadFileHandlers();
			const res = await fetch('/api/editor/files');
			if (!res.ok) {
				showToast('Failed to list workspace files', 'error');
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

	async function discardHostedChanges(path: string) {
		await fetch('/api/editor/file-handlers/discard', {
			method: 'POST',
			headers: { 'Content-Type': 'application/json' },
			body: JSON.stringify({ path })
		}).catch(() => {});
		hostedDirtyByPath = { ...hostedDirtyByPath, [path]: false };
	}

	function promptUnsavedHostedSwitch(currentPath: string, onProceed: () => Promise<void> | void) {
		const currentTab = openTabs[currentPath];
		const fileName = currentTab?.name ?? currentPath.split('/').pop() ?? currentPath;
		pendingConfirm = {
			title: 'Unsaved Changes',
			message: `"${fileName}" has unsaved changes. Save or discard before leaving this tab?`,
			confirmLabel: 'Save & Switch',
			secondaryLabel: 'Discard Changes',
			onConfirm: async () => {
				if (currentTab) {
					const ok = await saveFileTab(currentTab);
					if (!ok) return;
				}
				await onProceed();
			},
			onSecondary: async () => {
				await discardHostedChanges(currentPath);
				await onProceed();
			}
		};
	}

	function performSwitchToTab(path: string) {
		const nextTab = openTabs[path];
		if (!nextTab || !editorInstance) return;

		hostedReopenAttempts = 0;
		hostedSessionError = null;

		if (!path.endsWith('.java') && fileHandlers.length === 0) {
			loadFileHandlers();
		}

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

	async function checkHostedDirty(path: string): Promise<boolean> {
		if (hostedDirtyByPath[path]) return true;
		if (!findFileHandler(path)) return false;
		if ((interactiveViewByPath[path] ?? 'ui') !== 'ui' && hostedEditorPath !== path) return false;
		try {
			const res = await fetch(`/api/editor/file-handlers/dirty?path=${encodeURIComponent(path)}`);
			if (!res.ok) return false;
			const data = await res.json();
			const dirty = Boolean(data.dirty);
			if (dirty) {
				hostedDirtyByPath = { ...hostedDirtyByPath, [path]: true };
			}
			return dirty;
		} catch {
			return false;
		}
	}

	async function switchToTab(path: string) {
		if (activePath && activePath !== path && (await checkHostedDirty(activePath))) {
			promptUnsavedHostedSwitch(activePath, () => performSwitchToTab(path));
			return;
		}
		performSwitchToTab(path);
	}

	let openFileSeq = 0;
	let openFileAbort: AbortController | null = null;
	let diagSeq = 0;

	async function openFile(path: string) {
		if (activePath && activePath !== path && (await checkHostedDirty(activePath))) {
			promptUnsavedHostedSwitch(activePath, () => openFile(path));
			return;
		}
		if (!path.endsWith('.java') && fileHandlers.length === 0) {
			await loadFileHandlers();
		}
		if (openTabs[path]) {
			performSwitchToTab(path);
			return;
		}

		const reqId = ++openFileSeq;
		openFileAbort?.abort();
		const controller = new AbortController();
		openFileAbort = controller;

		loadingFile = true;
		try {
			const res = await fetch(`/api/editor/file?path=${encodeURIComponent(path)}`, {
				signal: controller.signal
			});
			const data = await res.json().catch(() => ({}));
			if (reqId !== openFileSeq) return;
			if (!res.ok) {
				showToast(data.error ?? 'Failed to open file', 'error');
				return;
			}

			const monaco = await ensureMonaco();
			if (reqId !== openFileSeq) return;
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
			performSwitchToTab(data.path);
		} catch (err) {
			if ((err as { name?: string })?.name !== 'AbortError') {
				showToast('Failed to open file', 'error');
			}
		} finally {
			if (reqId === openFileSeq) {
				loadingFile = false;
			}
		}
	}

	function performCloseTab(path: string) {
		const tab = openTabs[path];
		if (!tab) return;

		const nextOrder = tabOrder.filter((p) => p !== path);
		const { [path]: _removed, ...rest } = openTabs;
		openTabs = rest;
		tabOrder = nextOrder;

		if (hostedDirtyByPath[path]) {
			const { [path]: _d, ...restDirty } = hostedDirtyByPath;
			hostedDirtyByPath = restDirty;
		}

		if (activePath === path) {
			const fallback = nextOrder[nextOrder.length - 1] ?? null;
			if (fallback) {
				performSwitchToTab(fallback);
			} else {
				activePath = null;
				editorInstance?.setModel(null);
				clearMarkers();
			}
		}

		tab.model.dispose();
		if (hostedEditorPath === path) {
			closeHostedEditor(path);
		}
	}

	async function closeTab(path: string) {
		const tab = openTabs[path];
		if (!tab) return;
		if (await checkHostedDirty(path)) {
			pendingConfirm = {
				title: 'Unsaved Changes',
				message: `"${tab.name}" has unsaved changes. Save or discard before closing?`,
				confirmLabel: 'Save & Close',
				secondaryLabel: 'Discard Changes',
				onConfirm: async () => {
					const ok = await saveFileTab(tab);
					if (ok) {
						performCloseTab(path);
					}
				},
				onSecondary: async () => {
					await discardHostedChanges(path);
					performCloseTab(path);
				}
			};
			return;
		}
		if (tab.currentContent !== tab.savedContent && !confirm(`Discard unsaved changes to ${tab.name}?`)) {
			return;
		}
		performCloseTab(path);
	}

	async function saveFileTab(tab: OpenTabState): Promise<boolean> {
		const handler = findFileHandler(tab.path);
		const mode = interactiveViewByPath[tab.path] ?? 'ui';
		if (handler && (mode === 'ui' || hostedDirtyByPath[tab.path])) {
			const res = await fetch('/api/editor/file-handlers/save', {
				method: 'POST',
				headers: { 'Content-Type': 'application/json' },
				body: JSON.stringify({ path: tab.path })
			});
			const data = await res.json().catch(() => ({}));
			if (!res.ok) {
				showToast(data.error ?? `Failed to save ${tab.name}`, 'error');
				return false;
			}
			hostedDirtyByPath = { ...hostedDirtyByPath, [tab.path]: false };
			const fileRes = await fetch(`/api/editor/file?path=${encodeURIComponent(tab.path)}`);
			if (fileRes.ok) {
				const fileData = await fileRes.json().catch(() => null);
				if (fileData && typeof fileData.content === 'string') {
					if (tab.model.getValue() !== fileData.content) {
						tab.model.setValue(fileData.content);
					}
					openTabs = {
						...openTabs,
						[tab.path]: {
							...tab,
							savedContent: fileData.content,
							currentContent: fileData.content
						}
					};
				}
			}
			return true;
		}

		const res = await fetch('/api/editor/file', {
			method: 'PUT',
			headers: { 'Content-Type': 'application/json' },
			body: JSON.stringify({ path: tab.path, content: tab.currentContent })
		});
		const data = await res.json().catch(() => ({}));
		if (!res.ok) {
			showToast(data.error ?? `Failed to save ${tab.name}`, 'error');
			return false;
		}
		openTabs = {
			...openTabs,
			[tab.path]: { ...tab, savedContent: tab.currentContent }
		};
		return true;
	}

	async function saveCurrentFile() {
		const tab = activeTab;
		if (!tab || saving) return;
		saving = true;
		try {
			if (!(await saveFileTab(tab))) return;
			showToast(`Saved ${tab.name}`, 'success');
			await runDiagnostics();
			await onTriggerBuild();
		} finally {
			saving = false;
		}
	}

	async function saveAllFiles() {
		const targets = dirtyPaths.map((p) => openTabs[p]).filter((t): t is OpenTabState => Boolean(t));
		if (targets.length === 0 || saving) return;
		saving = true;
		try {
			for (const tab of targets) {
				if (!(await saveFileTab(tab))) return;
			}
			showToast(`Saved ${targets.length} file${targets.length === 1 ? '' : 's'}`, 'success');
			await runDiagnostics();
			await onTriggerBuild();
		} finally {
			saving = false;
		}
	}

	async function createFile(e: SubmitEvent) {
		e.preventDefault();
		const name = newFileName.trim();
		if (!name || name.includes('/') || name.includes('\\')) {
			if (name.includes('/') || name.includes('\\')) {
				showToast('Enter only the file name (create in a folder via right-click)', 'error');
			}
			return;
		}
		const target = newFileDir ? `${newFileDir}/${name}` : name;
		const res = await fetch('/api/editor/file/create', {
			method: 'POST',
			headers: { 'Content-Type': 'application/json' },
			body: JSON.stringify({ path: target })
		});
		const data = await res.json().catch(() => ({}));
		if (!res.ok) {
			showToast(data.error ?? 'Failed to create file', 'error');
			return;
		}
		creatingFile = false;
		showToast(`Created ${name}`, 'success');
		await loadFiles();
		await openFile(data.path);
	}

	function requestDelete(path: string) {
		const name = path.split('/').pop() ?? path;
		pendingConfirm = {
			title: 'Delete File',
			message: `Are you sure you want to permanently delete "${name}" (${path})?`,
			confirmLabel: 'Delete',
			destructive: true,
			onConfirm: async () => {
				const res = await fetch(`/api/editor/file?path=${encodeURIComponent(path)}`, {
					method: 'DELETE'
				});
				if (!res.ok) {
					const data = await res.json().catch(() => ({}));
					showToast(data.error ?? 'Failed to delete file', 'error');
					return;
				}
				if (openTabs[path]) {
					openTabs[path].currentContent = openTabs[path].savedContent;
					closeTab(path);
				}
				showToast(`Deleted ${name}`, 'success');
				await loadFiles();
			}
		};
	}

	function startRename(path: string) {
		renamingPath = path;
		renameValue = path.split('/').pop() ?? path;
	}

	async function executeMoveOrRename(fromPath: string, toPath: string) {
		const res = await fetch('/api/editor/file/rename', {
			method: 'POST',
			headers: { 'Content-Type': 'application/json' },
			body: JSON.stringify({ fromPath, toPath })
		});
		const data = await res.json().catch(() => ({}));
		if (!res.ok) {
			showToast(data.error ?? 'Failed to move/rename file', 'error');
			return;
		}
		const finalTo: string = data.toPath ?? toPath;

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

	function submitRename(e: SubmitEvent) {
		e.preventDefault();
		if (!renamingPath) return;
		const fromPath = renamingPath;
		const newName = renameValue.trim();
		if (!newName || newName.includes('/') || newName.includes('\\')) {
			if (newName.includes('/') || newName.includes('\\')) {
				showToast('Use drag & drop to move files between folders', 'error');
			}
			renamingPath = null;
			return;
		}
		const oldName = fromPath.split('/').pop() ?? fromPath;
		if (newName === oldName) {
			renamingPath = null;
			return;
		}
		const dir = fromPath.includes('/') ? fromPath.substring(0, fromPath.lastIndexOf('/')) : '';
		const toPath = dir ? `${dir}/${newName}` : newName;
		renamingPath = null;

		pendingConfirm = {
			title: 'Rename File',
			message: `Rename "${oldName}" to "${newName}"?`,
			confirmLabel: 'Rename',
			onConfirm: () => executeMoveOrRename(fromPath, toPath)
		};
	}

	function handleDropOnDir(e: DragEvent, targetDir: string) {
		e.preventDefault();
		e.stopPropagation();
		dragOverDir = null;
		const fromPath = draggedFilePath || e.dataTransfer?.getData('text/plain');
		draggedFilePath = null;
		if (!fromPath) return;

		const fileName = fromPath.split('/').pop() ?? fromPath;
		const toPath = targetDir ? `${targetDir}/${fileName}` : fileName;
		if (toPath === fromPath) return;

		const destLabel = targetDir || 'workspace root';
		pendingConfirm = {
			title: 'Move File',
			message: `Move "${fileName}" to "${destLabel}"?`,
			confirmLabel: 'Move',
			onConfirm: () => executeMoveOrRename(fromPath, toPath)
		};
	}

	async function runPendingConfirm() {
		if (!pendingConfirm) return;
		confirmBusy = true;
		try {
			await pendingConfirm.onConfirm();
			pendingConfirm = null;
		} finally {
			confirmBusy = false;
		}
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
		const reqDiagId = ++diagSeq;
		try {
			const res = await fetch('/api/editor/diagnostics', {
				method: 'POST',
				headers: { 'Content-Type': 'application/json' },
				body: JSON.stringify({
					path: tab.path,
					content: tab.currentContent
				})
			});
			if (!res.ok || reqDiagId !== diagSeq || activePath !== tab.path) return;
			const data = await res.json();
			if (reqDiagId !== diagSeq || activePath !== tab.path) return;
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
	<!-- Main Split -->
	<div class="flex-1 flex min-h-0 {resizingSidebar || resizingDiagnostics ? 'select-none' : ''}">
		{#if showFiles}
		<!-- File Explorer -->
		<aside
			style="width: {fileSidebarWidth}px"
			class="shrink-0 bg-zinc-950/60 flex flex-col min-h-0"
		>
			<div class="flex items-center justify-between h-9 px-2 border-b border-zinc-800/80 shrink-0">
				<button
					type="button"
					onclick={() => (showFiles = false)}
					title="Hide file explorer"
					aria-label="Hide file explorer"
					class="flex items-center gap-1.5 rounded px-1.5 py-1 text-[11px] font-semibold uppercase tracking-wider text-zinc-400 hover:bg-zinc-800/80 hover:text-zinc-200 transition cursor-pointer"
				>
					<svg class="w-3.5 h-3.5 shrink-0" viewBox="0 0 20 20" fill="currentColor">
						<path
							fill-rule="evenodd"
							d="M15.79 14.77a.75.75 0 01-1.06.02l-4.5-4.25a.75.75 0 010-1.08l4.5-4.25a.75.75 0 111.04 1.08L11.832 10l3.938 3.71a.75.75 0 01.02 1.06zm-6 0a.75.75 0 01-1.06.02l-4.5-4.25a.75.75 0 010-1.08l4.5-4.25a.75.75 0 111.04 1.08L5.832 10l3.938 3.71a.75.75 0 01.02 1.06z"
							clip-rule="evenodd"
						/>
					</svg>
					<span>Files</span>
				</button>
				<button
					type="button"
					onclick={() => {
						if (!creatingFile) {
							newFileDir = activePath && activePath.includes('/') ? activePath.substring(0, activePath.lastIndexOf('/')) : '';
							newFileName = 'MyPipeline.java';
						}
						creatingFile = !creatingFile;
					}}
					class="rounded border border-sky-700/70 bg-sky-950/60 px-2 py-0.5 text-[11px] font-medium text-sky-300 hover:bg-sky-900/70 cursor-pointer"
				>
					+ New
				</button>
			</div>

			{#if creatingFile}
				<form onsubmit={createFile} class="p-2 border-b border-zinc-800 space-y-1.5 bg-zinc-900/70">
					<div class="text-[10px] font-mono text-zinc-400 truncate" title={newFileDir || 'workspace root'}>
						In: {newFileDir ? `${newFileDir.split('/').slice(-2).join('/')}/` : 'workspace root'}
					</div>
					<input
						type="text"
						bind:value={newFileName}
						placeholder="MyPipeline.java"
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

			<div
				role="tree"
				tabindex="0"
				class="flex-1 overflow-y-auto p-1.5 space-y-0.5 focus:outline-none {dragOverDir === '' ? 'bg-sky-500/5 ring-1 ring-inset ring-sky-500/30' : ''}"
				ondragover={(e) => {
					if (draggedFilePath) {
						e.preventDefault();
						dragOverDir = '';
					}
				}}
				ondragleave={() => {
					if (dragOverDir === '') dragOverDir = null;
				}}
				ondrop={(e) => handleDropOnDir(e, '')}
			>
				{#if loadingFiles}
					<div class="p-3 text-xs text-zinc-500">Loading files...</div>
				{:else if treeRows.length === 0}
					<div class="p-3 text-xs text-zinc-500">No editable files in this workspace.</div>
				{:else}
					{#each treeRows as row (row.type + ':' + row.path)}
						{#if row.type === 'dir'}
							<div
								role="treeitem"
								aria-selected={false}
								aria-expanded={row.expanded}
								tabindex="-1"
								onclick={() => toggleDir(row.path)}
								onkeydown={(e) => (e.key === 'Enter' || e.key === ' ') && toggleDir(row.path)}
								style="padding-left: {row.depth * 12 + 8}px"
								class="w-full flex items-center gap-1 rounded-md pr-2 py-1 text-left text-xs text-zinc-300 hover:bg-zinc-800/70 transition cursor-pointer"
							>
								<svg
									class="w-3.5 h-3.5 text-zinc-400 shrink-0 transition-transform {row.expanded ? 'rotate-90' : ''}"
									viewBox="0 0 20 20"
									fill="currentColor"
								>
									<path
										fill-rule="evenodd"
										d="M7.21 14.77a.75.75 0 01.02-1.06L11.168 10 7.23 6.29a.75.75 0 111.04-1.08l4.5 4.25a.75.75 0 010 1.08l-4.5 4.25a.75.75 0 01-1.06-.02z"
										clip-rule="evenodd"
									/>
								</svg>
								<svg class="w-3.5 h-3.5 text-amber-400/80 shrink-0" viewBox="0 0 20 20" fill="currentColor">
									<path d="M2 6a2 2 0 012-2h4l2 2h6a2 2 0 012 2v6a2 2 0 01-2 2H4a2 2 0 01-2-2V6z" />
								</svg>
								<div class="flex items-center whitespace-nowrap overflow-hidden min-w-0 font-mono text-[11px]">
									{#each row.segments as seg, idx (seg.path)}
										{#if idx > 0}
											<span class="text-zinc-600 px-0.5 select-none">/</span>
										{/if}
										<span
											role="button"
											tabindex="-1"
											oncontextmenu={(e) => {
												e.stopPropagation();
												openContextMenu(e, 'dir', seg.path);
											}}
											ondragover={(e) => {
												if (draggedFilePath) {
													e.preventDefault();
													e.stopPropagation();
													dragOverDir = seg.path;
												}
											}}
											ondragleave={(e) => {
												e.stopPropagation();
												if (dragOverDir === seg.path) dragOverDir = null;
											}}
											ondrop={(e) => handleDropOnDir(e, seg.path)}
											title={seg.path}
											class="rounded px-1 py-0.2 transition {dragOverDir === seg.path
												? 'bg-sky-500/25 text-sky-100 ring-1 ring-sky-400'
												: draggedFilePath
													? 'drop-breathe text-zinc-100'
													: 'text-zinc-200 hover:bg-zinc-700/60'}"
										>
											{seg.label}
										</span>
									{/each}
								</div>
							</div>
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
								<button
									type="button"
									draggable="true"
									ondragstart={(e) => {
										draggedFilePath = row.path;
										e.dataTransfer?.setData('text/plain', row.path);
									}}
									ondragend={() => {
										draggedFilePath = null;
										dragOverDir = null;
									}}
									onclick={() => openFile(row.path)}
									oncontextmenu={(e) => openContextMenu(e, 'file', row.path)}
									style="padding-left: {row.depth * 12 + 20}px"
									class="w-full flex items-center gap-1.5 rounded-md pr-2 py-1 text-left text-xs transition cursor-pointer {isActive
										? 'bg-sky-500/15 text-sky-200 border border-sky-500/30'
										: 'text-zinc-300 hover:bg-zinc-800/70 border border-transparent'}"
									title={row.path}
								>
									<span
										class="h-1.5 w-1.5 rounded-full shrink-0 {row.file?.extension === 'java'
											? 'bg-sky-400'
											: 'bg-zinc-500'}"
									></span>
									<span class="truncate font-mono text-[11px]">{row.label}</span>
								</button>
							{/if}
						{/if}
					{/each}
				{/if}
			</div>
		</aside>
		<button
			type="button"
			aria-label="Resize file explorer"
			onmousedown={startSidebarResize}
			class="w-1 shrink-0 cursor-col-resize border-r border-zinc-800 hover:border-sky-500 hover:bg-sky-500/40 transition focus:outline-none {resizingSidebar
				? 'border-sky-500 bg-sky-500/50'
				: ''}"
		></button>
		{/if}

		<!-- Tabs + Editor + Diagnostics -->
		<div class="flex-1 flex flex-col min-w-0 min-h-0">
			<!-- Open Tabs + Save Bar -->
			<div class="flex items-center justify-between border-b border-zinc-800 bg-zinc-950/80 h-9 shrink-0">
				<div class="flex items-center flex-1 min-w-0 h-full overflow-x-auto">
					{#if !showFiles}
						<div class="shrink-0 h-full flex items-center px-2 border-r border-zinc-800/80">
							<button
								type="button"
								onclick={() => (showFiles = true)}
								title="Show file explorer"
								aria-label="Show file explorer"
								class="flex items-center gap-1.5 rounded px-1.5 py-1 text-[11px] font-semibold uppercase tracking-wider text-zinc-400 hover:bg-zinc-800/80 hover:text-zinc-200 transition cursor-pointer"
							>
								<svg class="w-3.5 h-3.5 shrink-0" viewBox="0 0 20 20" fill="currentColor">
									<path
										fill-rule="evenodd"
										d="M10.21 14.77a.75.75 0 01.02-1.06L14.168 10 10.23 6.29a.75.75 0 111.04-1.08l4.5 4.25a.75.75 0 010 1.08l-4.5 4.25a.75.75 0 01-1.06-.02zm-6 0a.75.75 0 01.02-1.06L8.168 10 4.23 6.29a.75.75 0 111.04-1.08l4.5 4.25a.75.75 0 010 1.08l-4.5 4.25a.75.75 0 01-1.06-.02z"
										clip-rule="evenodd"
									/>
								</svg>
								<span>Files</span>
							</button>
						</div>
					{/if}
					{#each tabOrder as path (path)}
						{@const tab = openTabs[path]}
						{#if tab}
							{@const isTabActive = path === activePath}
							{@const tabDirty = isTabDirty(path)}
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
									aria-label="Close tab"
									class="rounded p-1 text-zinc-400 hover:bg-zinc-700/70 hover:text-zinc-100 transition cursor-pointer"
								>
									<svg class="w-3.5 h-3.5" viewBox="0 0 20 20" fill="currentColor">
										<path
											d="M6.28 5.22a.75.75 0 00-1.06 1.06L8.94 10l-3.72 3.72a.75.75 0 101.06 1.06L10 11.06l3.72 3.72a.75.75 0 101.06-1.06L11.06 10l3.72-3.72a.75.75 0 00-1.06-1.06L10 8.94 6.28 5.22z"
										/>
									</svg>
								</button>
							</div>
						{/if}
					{/each}
				</div>

				<div class="shrink-0 flex items-center gap-2 px-2.5 py-1 border-l border-zinc-800/80">
					{#if hasInteractiveView}
						<button
							type="button"
							onclick={toggleInteractiveView}
							title={activeInteractiveMode === 'ui'
								? 'Switch to raw text view'
								: 'Switch to interactive view'}
							class="inline-grid items-center rounded border border-zinc-700/80 bg-zinc-900 px-2.5 py-0.5 text-[11px] font-medium text-zinc-200 hover:bg-zinc-800 transition cursor-pointer"
						>
							<span class="col-start-1 row-start-1 text-center {activeInteractiveMode === 'ui' ? '' : 'invisible'}">
								Text View
							</span>
							<span class="col-start-1 row-start-1 text-center {activeInteractiveMode === 'json' ? '' : 'invisible'}">
								Interactive View
							</span>
						</button>
					{/if}
					<button
						type="button"
						onclick={saveCurrentFile}
						disabled={saving || !activePath || !isDirty}
						title="Save current file and build (Ctrl+S)"
						class="rounded border border-zinc-700 bg-zinc-800 px-2.5 py-0.5 text-[11px] font-medium text-zinc-200 hover:bg-zinc-700 disabled:opacity-40 cursor-pointer"
					>
						Save
					</button>
					<button
						type="button"
						onclick={saveAllFiles}
						disabled={saving || dirtyPaths.length === 0}
						title="Save all modified files and build (Ctrl+Shift+S)"
						class="rounded bg-sky-600 px-2.5 py-0.5 text-[11px] font-medium text-white hover:bg-sky-500 disabled:opacity-40 cursor-pointer"
					>
						Save All
					</button>
				</div>
			</div>

			<div class="flex-1 relative min-h-0 bg-[#1e1e1e]">
				{#if loadingFile}
					<div class="absolute inset-0 z-20 flex items-center justify-center bg-zinc-950/60 text-xs text-zinc-400">
						Loading file...
					</div>
				{/if}
				{#if !activePath && !loadingFile}
					<div class="absolute inset-0 flex items-center justify-center text-xs text-zinc-500">
						Select or create a file to start editing.
					</div>
				{/if}
				{#if isWorkspaceConfigActive && activeInteractiveMode === 'ui' && activeTab}
					<div class="absolute inset-0 z-10">
						<WorkspaceConfigEditor
							content={activeTab.currentContent}
							onChange={updateWorkspaceConfigContent}
						/>
					</div>
				{/if}
				{#if hostedEditorBasePath}
					{@const showHostedCanvas =
						!isWorkspaceConfigActive &&
						Boolean(activeFileHandler && activeInteractiveMode === 'ui' && activePath)}
					{@const showHostedLoading = loadingHostedEditor || hostedEditorPath !== activePath}
					<div class="absolute inset-0 z-10 bg-[#1e1e1e]" class:hidden={!showHostedCanvas}>
						{#if showHostedLoading}
							<div class="w-full h-full flex items-center justify-center">
								<InitializingIndicator label="Initializing" />
							</div>
						{/if}
						<div class="w-full h-full" class:hidden={showHostedLoading}>
							<HostedCanvasEditor basePath={hostedEditorBasePath} onSessionLost={handleHostedSessionLost} />
						</div>
					</div>
				{:else if !isWorkspaceConfigActive && activeFileHandler && activeInteractiveMode === 'ui' && activePath}
					<div class="absolute inset-0 z-10 bg-[#1e1e1e]">
						{#if hostedSessionError}
							<div class="w-full h-full flex flex-col items-center justify-center gap-3 px-6 text-center">
								<p class="text-xs text-zinc-300">{hostedSessionError}</p>
								<div class="flex items-center gap-2">
									<button
										type="button"
										onclick={retryHostedEditor}
										class="rounded-md bg-sky-600 px-3 py-1.5 text-xs font-medium text-white hover:bg-sky-500 cursor-pointer"
									>
										Reopen Editor
									</button>
									<button
										type="button"
										onclick={() => activePath && applyInteractiveViewMode(activePath, 'json')}
										class="rounded-md border border-zinc-700 bg-zinc-800 px-3 py-1.5 text-xs text-zinc-200 hover:bg-zinc-700 cursor-pointer"
									>
										Text View
									</button>
								</div>
							</div>
						{:else}
							<div class="w-full h-full flex items-center justify-center">
								<InitializingIndicator label="Initializing" />
							</div>
						{/if}
					</div>
				{/if}
				<div bind:this={editorContainer} class="w-full h-full"></div>
			</div>

			<!-- Diagnostics Footer -->
			<div class="bg-zinc-950">
				{#if showDiagnostics && diagnostics.length > 0}
					<button
						type="button"
						aria-label="Resize diagnostics panel"
						onmousedown={startDiagnosticsResize}
						class="block w-full h-1 cursor-row-resize border-t border-zinc-800 hover:border-sky-500 hover:bg-sky-500/40 transition focus:outline-none {resizingDiagnostics
							? 'border-sky-500 bg-sky-500/50'
							: ''}"
					></button>
				{:else}
					<div class="border-t border-zinc-800"></div>
				{/if}
				<button
					type="button"
					onclick={() => diagnostics.length > 0 && (showDiagnostics = !showDiagnostics)}
					class="w-full flex items-center justify-between px-3 py-1.5 text-xs font-mono text-left {diagnostics.length > 0
						? 'hover:bg-zinc-900 cursor-pointer'
						: 'cursor-default'}"
				>
					{#if diagnostics.length === 0}
						<span class="text-emerald-400">Build: 0 problems</span>
					{:else}
						<span class={errorCount > 0 ? 'text-rose-400' : 'text-amber-300'}>
							Build: {errorCount} {errorCount === 1 ? 'error' : 'errors'}, {warningCount} {warningCount === 1 ? 'warning' : 'warnings'}
						</span>
						<span class="inline-flex items-center gap-1 font-sans text-xs font-medium text-zinc-300">
							<svg
								class="w-3.5 h-3.5 transition-transform {showDiagnostics ? 'rotate-90' : ''}"
								viewBox="0 0 20 20"
								fill="currentColor"
							>
								<path
									fill-rule="evenodd"
									d="M7.21 14.77a.75.75 0 01.02-1.06L11.168 10 7.23 6.29a.75.75 0 111.04-1.08l4.5 4.25a.75.75 0 010 1.08l-4.5 4.25a.75.75 0 01-1.06-.02z"
									clip-rule="evenodd"
								/>
							</svg>
							<span>{showDiagnostics ? 'Hide' : 'Show'}</span>
						</span>
					{/if}
				</button>

				{#if showDiagnostics && diagnostics.length > 0}
					<div
						style="height: {diagnosticsHeight}px"
						class="border-t border-zinc-800/70 px-2 py-1.5 overflow-y-auto space-y-1"
					>
						{#each groupedDiagnostics as group (group.file)}
							{@const fileKey = `file:${group.file}`}
							{@const fileExpanded = !(collapsedDiagNodes[fileKey] ?? false)}
							<div>
								<button
									type="button"
									onclick={() => toggleDiagNode(fileKey)}
									class="w-full flex items-center justify-between gap-2 rounded px-1.5 py-1 text-left text-xs hover:bg-zinc-900 cursor-pointer"
									title={group.file}
								>
									<span class="flex items-center gap-1.5 min-w-0">
										<svg
											class="w-3.5 h-3.5 text-zinc-400 shrink-0 transition-transform {fileExpanded ? 'rotate-90' : ''}"
											viewBox="0 0 20 20"
											fill="currentColor"
										>
											<path
												fill-rule="evenodd"
												d="M7.21 14.77a.75.75 0 01.02-1.06L11.168 10 7.23 6.29a.75.75 0 111.04-1.08l4.5 4.25a.75.75 0 010 1.08l-4.5 4.25a.75.75 0 01-1.06-.02z"
												clip-rule="evenodd"
											/>
										</svg>
										<span class="font-mono text-xs font-medium text-zinc-200 shrink-0">{group.fileName}</span>
										{#if group.dirLabel}
											<span class="font-mono text-[11px] text-zinc-500 truncate">{group.dirLabel}</span>
										{/if}
									</span>
									<span class="shrink-0 font-mono text-[11px] flex items-center gap-2">
										{#if group.errors.length > 0}
											<span class="text-rose-400">{group.errors.length}E</span>
										{/if}
										{#if group.warnings.length > 0}
											<span class="text-amber-300">{group.warnings.length}W</span>
										{/if}
									</span>
								</button>

								{#if fileExpanded}
									<div class="pl-4 space-y-0.5">
										{#each [
											{ type: 'error', label: 'Errors', items: group.errors, color: 'text-rose-400' },
											{ type: 'warning', label: 'Warnings', items: group.warnings, color: 'text-amber-300' }
										] as sev (sev.type)}
											{#if sev.items.length > 0}
												{@const sevKey = `sev:${group.file}:${sev.type}`}
												{@const sevExpanded = !(collapsedDiagNodes[sevKey] ?? false)}
												<div>
													<button
														type="button"
														onclick={() => toggleDiagNode(sevKey)}
														class="w-full flex items-center gap-1.5 rounded px-1.5 py-0.5 text-left text-[11px] hover:bg-zinc-900 cursor-pointer"
													>
														<svg
															class="w-3.5 h-3.5 text-zinc-500 shrink-0 transition-transform {sevExpanded ? 'rotate-90' : ''}"
															viewBox="0 0 20 20"
															fill="currentColor"
														>
															<path
																fill-rule="evenodd"
																d="M7.21 14.77a.75.75 0 01.02-1.06L11.168 10 7.23 6.29a.75.75 0 111.04-1.08l4.5 4.25a.75.75 0 010 1.08l-4.5 4.25a.75.75 0 01-1.06-.02z"
																clip-rule="evenodd"
															/>
														</svg>
														<span class="font-medium {sev.color}">{sev.label} ({sev.items.length})</span>
													</button>

													{#if sevExpanded}
														<div class="pl-4 space-y-0.5">
															{#each sev.items as d}
																<button
																	type="button"
																	onclick={() => jumpToDiagnostic(d)}
																	title={d.message}
																	class="group w-full text-left flex items-start gap-2 rounded px-1.5 py-0.5 text-[11px] font-mono hover:bg-zinc-900 cursor-pointer {sev.type === 'error'
																		? 'text-rose-200'
																		: 'text-amber-200'}"
																>
																	<span class="shrink-0 text-zinc-500">L{d.line}:{d.column}</span>
																	<span class="truncate group-hover:whitespace-normal group-hover:break-words">
																		{d.message}
																	</span>
																</button>
															{/each}
														</div>
													{/if}
												</div>
											{/if}
										{/each}
									</div>
								{/if}
							</div>
						{/each}
					</div>
				{/if}
			</div>
		</div>
	</div>
</div>

{#if contextMenu}
	<button
		type="button"
		aria-label="Close context menu"
		onclick={() => (contextMenu = null)}
		oncontextmenu={(e) => {
			e.preventDefault();
			contextMenu = null;
		}}
		class="fixed inset-0 z-40 cursor-default"
	></button>
	<div
		style="left: {contextMenu.x}px; top: {contextMenu.y}px"
		class="fixed z-50 w-44 rounded-lg border border-zinc-700 bg-zinc-900 shadow-2xl py-1 text-xs"
	>
		{#if contextMenu.type === 'dir'}
			<button
				type="button"
				onclick={() =>
					withContextPath((dirPath) => {
						newFileDir = dirPath;
						newFileName = 'MyPipeline.java';
						creatingFile = true;
					})}
				class="w-full text-left px-3 py-1.5 text-zinc-200 hover:bg-zinc-800 cursor-pointer"
			>
				New File Here...
			</button>
			<button
				type="button"
				onclick={() => withContextPath(toggleDir)}
				class="w-full text-left px-3 py-1.5 text-zinc-200 hover:bg-zinc-800 cursor-pointer"
			>
				{expandedDirs[contextMenu.path] ? 'Collapse Folder' : 'Expand Folder'}
			</button>
		{:else}
			<button
				type="button"
				onclick={() => withContextPath(openFile)}
				class="w-full text-left px-3 py-1.5 text-zinc-200 hover:bg-zinc-800 cursor-pointer"
			>
				Open
			</button>
			<button
				type="button"
				onclick={() => withContextPath(startRename)}
				class="w-full text-left px-3 py-1.5 text-zinc-200 hover:bg-zinc-800 cursor-pointer"
			>
				Rename...
			</button>
			<button
				type="button"
				onclick={() =>
					withContextPath((filePath) => {
						navigator.clipboard?.writeText(filePath);
					})}
				class="w-full text-left px-3 py-1.5 text-zinc-200 hover:bg-zinc-800 cursor-pointer"
			>
				Copy Path
			</button>
			<div class="my-1 border-t border-zinc-800"></div>
			<button
				type="button"
				onclick={() => withContextPath(requestDelete)}
				class="w-full text-left px-3 py-1.5 text-rose-400 hover:bg-rose-950/50 cursor-pointer"
			>
				Delete
			</button>
		{/if}
	</div>
{/if}

{#if pendingConfirm}
	<div class="fixed inset-0 z-50 flex items-center justify-center bg-black/70 backdrop-blur-xs p-4">
		<div class="w-full max-w-sm rounded-xl border border-zinc-700 bg-zinc-900 shadow-2xl overflow-hidden">
			<div class="border-b border-zinc-800 px-4 py-3">
				<h3 class="text-sm font-semibold text-zinc-100">{pendingConfirm.title}</h3>
			</div>
			<div class="px-4 py-3.5 text-xs text-zinc-300 leading-relaxed">
				{pendingConfirm.message}
			</div>
			<div class="flex items-center justify-end gap-2 border-t border-zinc-800 px-4 py-2.5 bg-zinc-950/60">
				<button
					type="button"
					disabled={confirmBusy}
					onclick={() => (pendingConfirm = null)}
					class="rounded-lg border border-zinc-700 bg-zinc-800 px-3 py-1.5 text-xs text-zinc-300 hover:bg-zinc-700 cursor-pointer disabled:opacity-50"
				>
					Cancel
				</button>
				{#if pendingConfirm.secondaryLabel && pendingConfirm.onSecondary}
					<button
						type="button"
						disabled={confirmBusy}
						onclick={async () => {
							if (!pendingConfirm?.onSecondary) return;
							confirmBusy = true;
							try {
								await pendingConfirm.onSecondary();
								pendingConfirm = null;
							} finally {
								confirmBusy = false;
							}
						}}
						class="rounded-lg border border-rose-800/70 bg-rose-950/60 px-3 py-1.5 text-xs font-medium text-rose-200 hover:bg-rose-900/70 cursor-pointer disabled:opacity-50"
					>
						{pendingConfirm.secondaryLabel}
					</button>
				{/if}
				<button
					type="button"
					disabled={confirmBusy}
					onclick={runPendingConfirm}
					class="rounded-lg px-3.5 py-1.5 text-xs font-medium text-white cursor-pointer disabled:opacity-50 {pendingConfirm.destructive
						? 'bg-rose-600 hover:bg-rose-500'
						: 'bg-sky-600 hover:bg-sky-500'}"
				>
					{confirmBusy ? 'Working...' : pendingConfirm.confirmLabel}
				</button>
			</div>
		</div>
	</div>
{/if}

<style>
	@keyframes dropBreathe {
		0%,
		100% {
			box-shadow: 0 0 0 1px rgba(56, 189, 248, 0.25);
		}
		50% {
			box-shadow: 0 0 0 1px rgba(56, 189, 248, 0.75);
		}
	}

	.drop-breathe {
		animation: dropBreathe 1.4s ease-in-out infinite;
	}

	:global(.monaco-editor .action-widget) {
		min-width: 280px !important;
		max-width: 520px !important;
	}

	:global(.monaco-editor .action-widget .monaco-list) {
		min-width: 100% !important;
	}
</style>
