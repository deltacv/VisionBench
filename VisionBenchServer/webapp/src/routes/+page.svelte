<script lang="ts">
	import { onMount } from 'svelte';

	interface Status {
		version: string;
		mjpegPort: number;
		activePipeline: string;
		activePipelineIndex: number;
		activeSource: string | null;
		paused: boolean;
		overlay: boolean;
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
	let activeTab = $state<'controls' | 'tuner' | 'build'>('controls');
	let pipelineFilter = $state('');
	let fpsHistory = $state<number[]>([]);
	let copiedStreamUrl = $state(false);
	let sliderBounds = $state<Record<string, { min: number; max: number }>>({});
	let streamContainer: HTMLElement | null = null;

	const streamUrl = $derived.by(() => {
		if (!status) return '';
		const host = typeof window !== 'undefined' ? window.location.hostname : 'localhost';
		return `http://${host}:${status.mjpegPort}/stream.mjpg?t=${streamNonce}`;
	});

	const filteredPipelines = $derived.by(() => {
		const q = pipelineFilter.trim().toLowerCase();
		if (!q) return pipelines;
		return pipelines.filter(
			(p) => p.name.toLowerCase().includes(q) || p.source.toLowerCase().includes(q)
		);
	});

	const fpsSparklinePoints = $derived.by(() => {
		if (fpsHistory.length < 2) return '';
		const maxFps = Math.max(30, ...fpsHistory);
		const w = 120;
		const h = 24;
		return fpsHistory
			.map((v, i) => {
				const x = (i / (fpsHistory.length - 1)) * w;
				const y = h - Math.min(1, v / maxFps) * (h - 4) - 2;
				return `${x.toFixed(1)},${y.toFixed(1)}`;
			})
			.join(' ');
	});

	function pushFpsSample(fps: number) {
		fpsHistory = [...fpsHistory.slice(-29), fps];
	}

	function isNumericType(field: TunableFieldInfo): boolean {
		return (
			field.allowMode === 'ONLY_NUMBERS' ||
			field.allowMode === 'ONLY_NUMBERS_DECIMAL' ||
			['int', 'Integer', 'double', 'Double', 'float', 'Float', 'long', 'Long', 'Scalar'].includes(
				field.type
			)
		);
	}

	function isDecimalType(field: TunableFieldInfo): boolean {
		return (
			field.allowMode === 'ONLY_NUMBERS_DECIMAL' ||
			['double', 'Double', 'float', 'Float', 'Scalar'].includes(field.type)
		);
	}

	function getBounds(fieldName: string, currentVal: number) {
		const existing = sliderBounds[fieldName];
		if (existing) return existing;
		const max = currentVal > 255 ? Math.ceil(currentVal * 1.5) : 255;
		const min = currentVal < 0 ? Math.floor(currentVal * 1.5) : 0;
		return { min, max };
	}

	function setBounds(fieldName: string, min: number, max: number) {
		sliderBounds = { ...sliderBounds, [fieldName]: { min, max } };
	}

	async function fetchAll() {
		const [statusRes, pipesRes, sourcesRes, tunablesRes] = await Promise.all([
			fetch('/api/status'),
			fetch('/api/pipelines'),
			fetch('/api/sources'),
			fetch('/api/tunables')
		]);
		if (statusRes.ok) {
			const s: Status = await statusRes.json();
			status = s;
			pushFpsSample(s.fps);
		}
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
					if (msg.status) pushFpsSample(msg.status.fps);
					tunables = msg.tunables ?? [];
					break;
				case 'status':
					status = msg.data;
					if (msg.data) pushFpsSample(msg.data.fps);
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
					if (buildStatus === 'FAILED') activeTab = 'build';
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

	async function toggleOverlay() {
		if (!status) return;
		await fetch('/api/stream/overlay', {
			method: 'POST',
			headers: { 'Content-Type': 'application/json' },
			body: JSON.stringify({ enabled: !status.overlay })
		});
	}

	async function triggerBuild() {
		await fetch('/api/workspace/build', { method: 'POST' });
	}

	async function updateTunable(name: string, index: number, value: string) {
		tunables = tunables.map((f) =>
			f.name === name
				? {
						...f,
						values: f.values.map((v) => (v.index === index ? { ...v, value } : v))
					}
				: f
		);

		await fetch(`/api/tunables/${encodeURIComponent(name)}`, {
			method: 'PATCH',
			headers: { 'Content-Type': 'application/json' },
			body: JSON.stringify({ index, value })
		});
	}

	async function copyStreamUrl() {
		if (!streamUrl) return;
		await navigator.clipboard.writeText(streamUrl.split('?')[0]);
		copiedStreamUrl = true;
		setTimeout(() => (copiedStreamUrl = false), 1500);
	}

	function toggleFullscreen() {
		if (!streamContainer) return;
		if (document.fullscreenElement) {
			document.exitFullscreen();
		} else {
			streamContainer.requestFullscreen();
		}
	}

	onMount(() => {
		fetchAll();
		connectWebSocket();
	});
</script>

<div class="min-h-screen bg-zinc-950 text-zinc-100 flex flex-col selection:bg-sky-500/30">
	<!-- Top Telemetry Header -->
	<header
		class="sticky top-0 z-20 border-b border-zinc-800/80 bg-zinc-900/90 backdrop-blur px-5 py-2.5 flex flex-wrap items-center justify-between gap-4"
	>
		<div class="flex items-center gap-3">
			<div
				class="h-8 w-8 rounded-lg bg-gradient-to-br from-sky-500 to-indigo-600 flex items-center justify-center font-bold text-white text-sm shadow-sm shadow-sky-500/20"
			>
				VB
			</div>
			<div>
				<div class="flex items-center gap-2">
					<span class="text-base font-semibold tracking-tight text-white">VisionBench</span>
					<span class="rounded bg-zinc-800 px-1.5 py-0.5 text-[11px] font-mono text-zinc-400">
						{status?.version ?? 'connecting...'}
					</span>
				</div>
				<div class="flex items-center gap-2 text-[11px] text-zinc-400">
					<span class="flex items-center gap-1 {wsConnected ? 'text-emerald-400' : 'text-amber-400'}">
						<span
							class="h-1.5 w-1.5 rounded-full {wsConnected ? 'bg-emerald-400' : 'bg-amber-400 animate-pulse'}"
						></span>
						{wsConnected ? 'Live WS' : 'Reconnecting'}
					</span>
					<span>•</span>
					<span class="font-mono truncate max-w-[220px]">{status?.activePipeline || 'No Pipeline'}</span>
				</div>
			</div>
		</div>

		<!-- Live Telemetry & Sparkline -->
		<div class="flex items-center gap-2.5 text-xs font-mono">
			{#if fpsSparklinePoints}
				<div class="hidden sm:flex items-center gap-2 rounded-lg border border-zinc-800 bg-zinc-950/80 px-2.5 py-1">
					<svg width="120" height="24" class="overflow-visible">
						<polyline
							fill="none"
							stroke="#34d399"
							stroke-width="1.75"
							stroke-linecap="round"
							stroke-linejoin="round"
							points={fpsSparklinePoints}
						/>
					</svg>
				</div>
			{/if}

			<div class="rounded-lg border border-zinc-800 bg-zinc-950/80 px-3 py-1.5">
				<span class="text-zinc-500">FPS</span>
				<span class="ml-1.5 font-semibold text-emerald-400">
					{status ? status.fps.toFixed(1) : '--'}
				</span>
			</div>
			<div class="rounded-lg border border-zinc-800 bg-zinc-950/80 px-3 py-1.5">
				<span class="text-zinc-500">PIPE</span>
				<span class="ml-1.5 font-semibold text-sky-400">{status?.pipelineMs ?? '--'} ms</span>
			</div>
			<div class="rounded-lg border border-zinc-800 bg-zinc-950/80 px-3 py-1.5">
				<span class="text-zinc-500">OVH</span>
				<span
					class="ml-1.5 font-semibold {(status?.overheadMs ?? 0) > 25 ? 'text-amber-400' : 'text-zinc-200'}"
				>
					{status?.overheadMs ?? '--'} ms
				</span>
			</div>
		</div>
	</header>

	<!-- Main Workspace -->
	<main class="flex-1 grid grid-cols-1 lg:grid-cols-12 gap-4 p-4 max-w-[1800px] w-full mx-auto">
		<!-- Video Viewport -->
		<section
			bind:this={streamContainer}
			class="lg:col-span-8 flex flex-col rounded-xl border border-zinc-800 bg-zinc-900 overflow-hidden shadow-lg"
		>
			<div class="flex flex-wrap items-center justify-between gap-2 border-b border-zinc-800 px-4 py-2.5 bg-zinc-900/95">
				<div class="flex items-center gap-2 text-sm font-medium">
					<span class="text-zinc-200">MJPEG Stream</span>
					{#if status?.paused}
						<span class="text-xs text-amber-400">· Paused</span>
					{/if}
				</div>

				<div class="flex items-center gap-1.5">
					<button
						onclick={toggleOverlay}
						disabled={!status}
						title="Toggle Skia/Canvas onDrawFrame overlay"
						class="rounded-md border border-zinc-700 bg-zinc-800 px-2.5 py-1 text-xs hover:bg-zinc-700 transition cursor-pointer disabled:opacity-50"
					>
						{status?.overlay ? 'Disable Overlay' : 'Enable Overlay'}
					</button>
					<button
						onclick={copyStreamUrl}
						disabled={!streamUrl}
						class="rounded-md border border-zinc-700 bg-zinc-800 px-2.5 py-1 text-xs hover:bg-zinc-700 transition cursor-pointer disabled:opacity-50"
					>
						{copiedStreamUrl ? 'Copied!' : 'Copy URL'}
					</button>
					<button
						onclick={() => (streamNonce += 1)}
						class="rounded-md border border-zinc-700 bg-zinc-800 px-2.5 py-1 text-xs hover:bg-zinc-700 transition cursor-pointer"
					>
						Reload
					</button>
					<button
						onclick={toggleFullscreen}
						class="rounded-md border border-zinc-700 bg-zinc-800 px-2.5 py-1 text-xs hover:bg-zinc-700 transition cursor-pointer"
					>
						Fullscreen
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

			<div class="relative flex-1 bg-black flex items-center justify-center min-h-[420px] p-2">
				{#if streamUrl}
					<img
						src={streamUrl}
						alt="VisionBench MJPEG Stream"
						class="max-h-[78vh] w-auto object-contain rounded"
					/>
				{:else}
					<p class="text-sm text-zinc-500">Waiting for stream...</p>
				{/if}
			</div>
		</section>

		<!-- Right Tabbed Sidebar -->
		<aside class="lg:col-span-4 flex flex-col rounded-xl border border-zinc-800 bg-zinc-900 overflow-hidden shadow-lg">
			<!-- Tabs -->
			<nav class="grid grid-cols-3 border-b border-zinc-800 bg-zinc-950/60 text-xs font-medium">
				<button
					onclick={() => (activeTab = 'controls')}
					class="py-2.5 text-center transition cursor-pointer border-b-2 {activeTab === 'controls'
						? 'border-sky-500 text-sky-400 bg-zinc-900'
						: 'border-transparent text-zinc-400 hover:text-zinc-200'}"
				>
					Pipeline
				</button>
				<button
					onclick={() => (activeTab = 'tuner')}
					class="py-2.5 text-center transition cursor-pointer border-b-2 {activeTab === 'tuner'
						? 'border-sky-500 text-sky-400 bg-zinc-900'
						: 'border-transparent text-zinc-400 hover:text-zinc-200'}"
				>
					Tuner ({tunables.length})
				</button>
				<button
					onclick={() => (activeTab = 'build')}
					class="py-2.5 text-center transition cursor-pointer border-b-2 flex items-center justify-center gap-1.5 {activeTab ===
					'build'
						? 'border-sky-500 text-sky-400 bg-zinc-900'
						: 'border-transparent text-zinc-400 hover:text-zinc-200'}"
				>
					<span>Build</span>
					{#if status?.buildRunning}
						<span class="h-2 w-2 rounded-full bg-sky-400 animate-ping"></span>
					{:else if buildStatus === 'FAILED'}
						<span class="h-2 w-2 rounded-full bg-rose-500"></span>
					{:else if buildStatus === 'SUCCESS'}
						<span class="h-2 w-2 rounded-full bg-emerald-500"></span>
					{/if}
				</button>
			</nav>

			<!-- Tab Content -->
			<div class="flex-1 p-4 overflow-y-auto max-h-[78vh] flex flex-col gap-4">
				{#if activeTab === 'controls'}
					<!-- Input Source -->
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

					<!-- Pipeline Search + List -->
					<div class="flex flex-col gap-2 flex-1 min-h-0">
						<div class="flex items-center justify-between">
							<span class="text-xs font-medium uppercase tracking-wider text-zinc-400">
								Pipelines ({pipelines.length})
							</span>
						</div>

						<input
							type="text"
							bind:value={pipelineFilter}
							placeholder="Filter pipelines..."
							class="rounded-lg border border-zinc-700 bg-zinc-950 px-3 py-1.5 text-xs text-zinc-100 placeholder:text-zinc-500 focus:border-sky-500 focus:outline-none"
						/>

						<div class="flex flex-col gap-1.5 overflow-y-auto max-h-[46vh] pr-1">
							{#each filteredPipelines as p}
								{@const isActive = p.index === status?.activePipelineIndex}
								<button
									onclick={() => selectPipeline(p.index)}
									class="w-full text-left rounded-lg border px-3 py-2 transition cursor-pointer flex items-center justify-between gap-2 {isActive
										? 'border-sky-500 bg-sky-500/15 text-white'
										: 'border-zinc-800 bg-zinc-950/70 text-zinc-300 hover:border-zinc-700 hover:bg-zinc-800/70'}"
								>
									<span class="text-sm font-medium truncate">{p.name}</span>
									<span
										class="shrink-0 rounded px-1.5 py-0.5 text-[10px] font-mono {p.source === 'CLASSPATH'
											? 'bg-zinc-800 text-zinc-400'
											: 'bg-indigo-500/20 text-indigo-300'}"
									>
										{p.source === 'CLASSPATH' ? 'CORE' : 'WORKSPACE'}
									</span>
								</button>
							{/each}
						</div>
					</div>
				{:else if activeTab === 'tuner'}
					{#if tunables.length === 0}
						<div class="flex-1 flex items-center justify-center text-center py-12">
							<p class="text-xs text-zinc-500">No tunable fields on the active pipeline.</p>
						</div>
					{:else}
						<div class="flex flex-col gap-3">
							{#each tunables as field}
								<div class="rounded-lg border border-zinc-800 bg-zinc-950/80 p-3 flex flex-col gap-2.5">
									<div class="flex items-center justify-between gap-2">
										<span class="text-sm font-medium text-zinc-100 truncate">{field.name}</span>
										<span class="rounded bg-zinc-800 px-1.5 py-0.5 text-[10px] font-mono text-zinc-400">
											{field.type}
										</span>
									</div>

									<div class="flex flex-col gap-2">
										{#each field.values as tv}
											{#if field.type === 'boolean' || field.type === 'Boolean'}
												<label class="flex items-center justify-between text-xs text-zinc-300 cursor-pointer">
													<span class="font-mono text-zinc-400">{tv.value}</span>
													<input
														type="checkbox"
														checked={tv.value === 'true'}
														onchange={(e) =>
															updateTunable(field.name, tv.index, String(e.currentTarget.checked))}
														class="h-4 w-4 rounded border-zinc-700 bg-zinc-900 accent-sky-500 cursor-pointer"
													/>
												</label>
											{:else if isNumericType(field)}
												{@const numVal = Number(tv.value) || 0}
												{@const bounds = getBounds(field.name, numVal)}
												{@const step = isDecimalType(field) ? 0.1 : 1}
												<div class="flex flex-col gap-1.5">
													<div class="flex items-center gap-2">
														{#if field.values.length > 1}
															<span class="text-[11px] font-mono text-zinc-500 w-6">[{tv.index}]</span>
														{/if}
														<input
															type="range"
															min={bounds.min}
															max={bounds.max}
															{step}
															value={numVal}
															oninput={(e) =>
																updateTunable(field.name, tv.index, e.currentTarget.value)}
															class="flex-1 accent-sky-500 cursor-pointer"
														/>
														<input
															type="number"
															{step}
															value={tv.value}
															onchange={(e) =>
																updateTunable(field.name, tv.index, e.currentTarget.value)}
															class="w-20 rounded border border-zinc-700 bg-zinc-900 px-2 py-1 text-xs font-mono text-zinc-100 text-right focus:border-sky-500 focus:outline-none"
														/>
													</div>
													{#if tv.index === 0}
														<div class="flex items-center justify-end gap-1.5 text-[10px] text-zinc-500 font-mono">
															<span>Range:</span>
															<input
																type="number"
																value={bounds.min}
																onchange={(e) =>
																	setBounds(field.name, Number(e.currentTarget.value), bounds.max)}
																class="w-14 rounded border border-zinc-800 bg-zinc-900 px-1 py-0.5 text-center text-zinc-300"
															/>
															<span>..</span>
															<input
																type="number"
																value={bounds.max}
																onchange={(e) =>
																	setBounds(field.name, bounds.min, Number(e.currentTarget.value))}
																class="w-14 rounded border border-zinc-800 bg-zinc-900 px-1 py-0.5 text-center text-zinc-300"
															/>
														</div>
													{/if}
												</div>
											{:else}
												<div class="flex items-center gap-2">
													{#if field.values.length > 1}
														<span class="text-[11px] font-mono text-zinc-500 w-6">[{tv.index}]</span>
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
				{:else}
					<!-- Build Workspace Tab -->
					<button
						onclick={triggerBuild}
						disabled={status?.buildRunning}
						class="w-full rounded-lg bg-sky-600 px-3 py-2 text-sm font-medium text-white hover:bg-sky-500 disabled:opacity-50 transition cursor-pointer"
					>
						{status?.buildRunning ? 'Building Workspace...' : 'Build Workspace'}
					</button>

					{#if buildStatus}
						<div class="rounded-lg border border-zinc-800 bg-zinc-950 p-3 text-xs flex-1 flex flex-col min-h-0">
							<div
								class="font-semibold mb-2 {buildStatus === 'SUCCESS'
									? 'text-emerald-400'
									: buildStatus === 'FAILED'
										? 'text-rose-400'
										: 'text-sky-400'}"
							>
								Build: {buildStatus}
							</div>
							{#if buildOutput}
								<pre
									class="flex-1 overflow-auto whitespace-pre-wrap text-[11px] font-mono text-zinc-300 leading-relaxed">{buildOutput}</pre>
							{/if}
						</div>
					{:else}
						<p class="text-xs text-zinc-500">
							Trigger a workspace Java build to recompile pipelines without restarting the server.
						</p>
					{/if}
				{/if}
			</div>
		</aside>
	</main>
</div>
