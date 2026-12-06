<script lang="ts">
	import { onMount } from 'svelte';

	interface Status {
		version: string;
		mjpegPort: number;
		activePipeline: string;
		activePipelineIndex: number;
		activeSource: string | null;
		paused: boolean;
		buildRunning: boolean;
		fps: number;
		pipelineMs: number;
		overheadMs: number;
	}

	interface PipelineInfo {
		index: number;
		name: string;
		fullName: string;
		source: string;
	}

	interface TunableValueInfo {
		index: number;
		value: string;
	}

	interface TunableFieldInfo {
		name: string;
		type: string;
		allowMode: string;
		values: TunableValueInfo[];
	}

	let status = $state<Status | null>(null);
	let pipelines = $state<PipelineInfo[]>([]);
	let sources = $state<string[]>([]);
	let tunables = $state<TunableFieldInfo[]>([]);
	let wsConnected = $state(false);
	let buildOutput = $state<string | null>(null);
	let buildStatus = $state<string | null>(null);
	let streamNonce = $state(0);

	const streamUrl = $derived.by(() => {
		if (!status) return '';
		const host = typeof window !== 'undefined' ? window.location.hostname : 'localhost';
		return `http://${host}:${status.mjpegPort}/stream.mjpg?t=${streamNonce}`;
	});

	async function fetchAll() {
		const [statusRes, pipesRes, sourcesRes, tunablesRes] = await Promise.all([
			fetch('/api/status'),
			fetch('/api/pipelines'),
			fetch('/api/sources'),
			fetch('/api/tunables')
		]);
		if (statusRes.ok) status = await statusRes.json();
		if (pipesRes.ok) {
			const data = await pipesRes.json();
			pipelines = data.pipelines ?? [];
		}
		if (sourcesRes.ok) {
			const data = await sourcesRes.json();
			sources = data.sources ?? [];
		}
		if (tunablesRes.ok) {
			tunables = await tunablesRes.json();
		}
	}

	function connectWebSocket() {
		const proto = window.location.protocol === 'https:' ? 'wss:' : 'ws:';
		const ws = new WebSocket(`${proto}//${window.location.host}/ws`);

		ws.onopen = () => {
			wsConnected = true;
		};

		ws.onmessage = (ev) => {
			const msg = JSON.parse(ev.data);
			switch (msg.type) {
				case 'snapshot':
					status = msg.status;
					tunables = msg.tunables ?? [];
					break;
				case 'status':
					status = msg.data;
					break;
				case 'pipelineChange':
					if (status) {
						status = {
							...status,
							activePipelineIndex: msg.data.index,
							activePipeline: msg.data.name
						};
					}
					break;
				case 'pipelineListRefresh':
					fetch('/api/pipelines')
						.then((r) => r.json())
						.then((d) => (pipelines = d.pipelines ?? []));
					break;
				case 'sourcesUpdated':
					sources = msg.data.sources ?? [];
					break;
				case 'tunablesUpdated':
					tunables = msg.data.fields ?? [];
					break;
				case 'buildStart':
					if (status) status = { ...status, buildRunning: true };
					buildStatus = 'BUILDING';
					break;
				case 'buildEnd':
					if (status) status = { ...status, buildRunning: false };
					buildStatus = msg.data.status ?? null;
					buildOutput = msg.data.output ?? null;
					break;
			}
		};

		ws.onclose = () => {
			wsConnected = false;
			setTimeout(connectWebSocket, 1500);
		};
	}

	async function selectPipeline(index: number) {
		await fetch('/api/pipelines/select', {
			method: 'POST',
			headers: { 'Content-Type': 'application/json' },
			body: JSON.stringify({ index })
		});
	}

	async function selectSource(name: string) {
		await fetch('/api/sources/select', {
			method: 'POST',
			headers: { 'Content-Type': 'application/json' },
			body: JSON.stringify({ name })
		});
	}

	async function togglePause() {
		if (!status) return;
		const endpoint = status.paused ? '/api/pipelines/resume' : '/api/pipelines/pause';
		await fetch(endpoint, { method: 'POST' });
	}

	async function triggerBuild() {
		await fetch('/api/workspace/build', { method: 'POST' });
	}

	async function updateTunable(name: string, index: number, value: string) {
		await fetch(`/api/tunables/${encodeURIComponent(name)}`, {
			method: 'PATCH',
			headers: { 'Content-Type': 'application/json' },
			body: JSON.stringify({ index, value })
		});
	}

	onMount(() => {
		fetchAll();
		connectWebSocket();
	});
</script>

<div class="min-h-screen bg-zinc-950 text-zinc-100 flex flex-col">
	<!-- Top Bar -->
	<header class="border-b border-zinc-800 bg-zinc-900/80 px-5 py-3 flex flex-wrap items-center justify-between gap-4">
		<div class="flex items-center gap-3">
			<span class="text-lg font-semibold tracking-tight text-white">VisionBench</span>
			<span class="rounded bg-zinc-800 px-2 py-0.5 text-xs font-mono text-zinc-300">
				{status?.version ?? 'connecting...'}
			</span>
			<span class="flex items-center gap-1.5 text-xs {wsConnected ? 'text-emerald-400' : 'text-amber-400'}">
				<span class="h-2 w-2 rounded-full {wsConnected ? 'bg-emerald-400' : 'bg-amber-400 animate-pulse'}"></span>
				{wsConnected ? 'Live' : 'Reconnecting'}
			</span>
		</div>

		<div class="flex items-center gap-3 text-xs font-mono">
			<div class="rounded-md bg-zinc-800/90 px-3 py-1.5">
				<span class="text-zinc-400">FPS</span>
				<span class="ml-1.5 font-semibold text-emerald-400">{status ? status.fps.toFixed(1) : '--'}</span>
			</div>
			<div class="rounded-md bg-zinc-800/90 px-3 py-1.5">
				<span class="text-zinc-400">Pipeline</span>
				<span class="ml-1.5 font-semibold text-sky-400">{status?.pipelineMs ?? '--'} ms</span>
			</div>
			<div class="rounded-md bg-zinc-800/90 px-3 py-1.5">
				<span class="text-zinc-400">Overhead</span>
				<span class="ml-1.5 font-semibold text-zinc-200">{status?.overheadMs ?? '--'} ms</span>
			</div>
		</div>
	</header>

	<!-- Main Content -->
	<main class="flex-1 grid grid-cols-1 lg:grid-cols-12 gap-4 p-4">
		<!-- Video Viewport -->
		<section class="lg:col-span-8 flex flex-col rounded-xl border border-zinc-800 bg-zinc-900 overflow-hidden">
			<div class="flex items-center justify-between border-b border-zinc-800 px-4 py-2.5">
				<div class="flex items-center gap-2 text-sm font-medium">
					<span>Stream</span>
					{#if status?.paused}
						<span class="rounded bg-amber-500/20 px-2 py-0.5 text-xs text-amber-300">Paused</span>
					{/if}
				</div>
				<div class="flex items-center gap-2">
					<button
						onclick={() => (streamNonce += 1)}
						class="rounded-md border border-zinc-700 bg-zinc-800 px-3 py-1 text-xs hover:bg-zinc-700 transition cursor-pointer"
					>
						Reload Stream
					</button>
					<button
						onclick={togglePause}
						disabled={!status}
						class="rounded-md px-3 py-1 text-xs font-medium transition cursor-pointer disabled:opacity-50 {status?.paused
							? 'bg-emerald-600 hover:bg-emerald-500 text-white'
							: 'bg-amber-600 hover:bg-amber-500 text-white'}"
					>
						{status?.paused ? 'Resume' : 'Pause'}
					</button>
				</div>
			</div>

			<div class="flex-1 bg-black flex items-center justify-center min-h-[360px] p-2">
				{#if streamUrl}
					<img
						src={streamUrl}
						alt="VisionBench MJPEG Stream"
						class="max-h-[75vh] w-auto object-contain rounded"
					/>
				{:else}
					<p class="text-sm text-zinc-500">Waiting for stream...</p>
				{/if}
			</div>
		</section>

		<!-- Controls Sidebar -->
		<aside class="lg:col-span-4 flex flex-col gap-4">
			<!-- Source & Pipeline -->
			<div class="rounded-xl border border-zinc-800 bg-zinc-900 p-4 flex flex-col gap-4">
				<div class="flex flex-col gap-1.5">
					<label for="source-select" class="text-xs font-medium uppercase tracking-wider text-zinc-400">
						Input Source
					</label>
					<select
						id="source-select"
						value={status?.activeSource ?? ''}
						onchange={(e) => selectSource(e.currentTarget.value)}
						class="rounded-lg border border-zinc-700 bg-zinc-950 px-3 py-2 text-sm text-zinc-100 focus:border-sky-500 focus:outline-none"
					>
						{#each sources as src}
							<option value={src} selected={src === status?.activeSource}>{src}</option>
						{/each}
					</select>
				</div>

				<div class="flex flex-col gap-1.5">
					<label for="pipeline-select" class="text-xs font-medium uppercase tracking-wider text-zinc-400">
						Pipeline
					</label>
					<select
						id="pipeline-select"
						value={status?.activePipelineIndex ?? 0}
						onchange={(e) => selectPipeline(Number(e.currentTarget.value))}
						class="rounded-lg border border-zinc-700 bg-zinc-950 px-3 py-2 text-sm text-zinc-100 focus:border-sky-500 focus:outline-none"
					>
						{#each pipelines as p}
							<option value={p.index}>
								{p.name} ({p.source})
							</option>
						{/each}
					</select>
				</div>

				<div class="flex items-center justify-between pt-1">
					<button
						onclick={triggerBuild}
						disabled={status?.buildRunning}
						class="w-full rounded-lg bg-sky-600 px-3 py-2 text-sm font-medium text-white hover:bg-sky-500 disabled:opacity-50 transition cursor-pointer"
					>
						{status?.buildRunning ? 'Building Workspace...' : 'Build Workspace'}
					</button>
				</div>

				{#if buildStatus}
					<div class="rounded-lg border border-zinc-800 bg-zinc-950 p-2.5 text-xs">
						<div class="font-semibold {buildStatus === 'SUCCESS' ? 'text-emerald-400' : buildStatus === 'FAILED' ? 'text-rose-400' : 'text-sky-400'}">
							Build: {buildStatus}
						</div>
						{#if buildOutput}
							<pre class="mt-1 max-h-32 overflow-auto whitespace-pre-wrap text-[11px] text-zinc-400">{buildOutput}</pre>
						{/if}
					</div>
				{/if}
			</div>

			<!-- Variable Tuner -->
			<div class="rounded-xl border border-zinc-800 bg-zinc-900 p-4 flex-1 flex flex-col gap-3">
				<h2 class="text-xs font-medium uppercase tracking-wider text-zinc-400">
					Variable Tuner ({tunables.length})
				</h2>

				{#if tunables.length === 0}
					<p class="text-xs text-zinc-500">No tunable fields on the active pipeline.</p>
				{:else}
					<div class="flex flex-col gap-3 max-h-[45vh] overflow-y-auto pr-1">
						{#each tunables as field}
							<div class="rounded-lg border border-zinc-800 bg-zinc-950 p-3 flex flex-col gap-2">
								<div class="flex items-center justify-between">
									<span class="text-sm font-medium text-zinc-200">{field.name}</span>
									<span class="text-[11px] font-mono text-zinc-500">{field.type}</span>
								</div>

								<div class="grid grid-cols-1 gap-2">
									{#each field.values as tv}
										{#if field.type === 'boolean' || field.type === 'Boolean'}
											<label class="flex items-center gap-2 text-xs text-zinc-300 cursor-pointer">
												<input
													type="checkbox"
													checked={tv.value === 'true'}
													onchange={(e) => updateTunable(field.name, tv.index, String(e.currentTarget.checked))}
													class="rounded border-zinc-700 bg-zinc-900 text-sky-500"
												/>
												<span>{tv.value}</span>
											</label>
										{:else}
											<div class="flex items-center gap-2">
												{#if field.values.length > 1}
													<span class="text-[11px] font-mono text-zinc-500 w-5">[{tv.index}]</span>
												{/if}
												<input
													type="text"
													value={tv.value}
													onchange={(e) => updateTunable(field.name, tv.index, e.currentTarget.value)}
													class="flex-1 rounded border border-zinc-700 bg-zinc-900 px-2.5 py-1 text-xs font-mono text-zinc-100 focus:border-sky-500 focus:outline-none"
												/>
											</div>
										{/if}
									{/each}
								</div>
							</div>
						{/each}
					</div>
				{/if}
			</div>
		</aside>
	</main>
</div>
