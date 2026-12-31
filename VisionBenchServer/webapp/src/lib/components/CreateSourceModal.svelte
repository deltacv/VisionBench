<script lang="ts">
	import { untrack } from 'svelte';
	import type { CameraDeviceInfo } from '../types';

	let {
		open,
		onClose
	}: {
		open: boolean;
		onClose: () => void;
	} = $props();

	let createSourceType = $state<'image' | 'video' | 'camera' | 'http'>('image');
	let sourceName = $state('');
	let filePath = $state('');
	let sourceWidth = $state(0);
	let sourceHeight = $state(0);
	let httpUrl = $state('');
	let selectOnCreate = $state(true);
	let uploadingFile = $state(false);
	let creatingSource = $state(false);
	let createSourceError = $state<string | null>(null);

	let cameras = $state<CameraDeviceInfo[]>([]);
	let loadingCameras = $state(false);
	let selectedCameraDev = $state<number | null>(null);
	let selectedResolution = $state('');
	let selectedFps = $state<number>(30);
	let selectedPixelFormat = $state('MJPEG');
	let exactPortMatch = $state(false);

	const selectedCamera = $derived(
		cameras.find((c) => c.dev === selectedCameraDev) ?? null
	);

	const cameraResolutions = $derived.by(() => {
		if (!selectedCamera) return [];
		const seen = new Set<string>();
		const out: string[] = [];
		for (const m of selectedCamera.modes) {
			const r = `${m.width}x${m.height}`;
			if (!seen.has(r)) {
				seen.add(r);
				out.push(r);
			}
		}
		return out;
	});

	const cameraFpsOptions = $derived.by(() => {
		if (!selectedCamera || !selectedResolution) return [];
		const [w, h] = selectedResolution.split('x').map(Number);
		const seen = new Set<number>();
		for (const m of selectedCamera.modes) {
			if (m.width === w && m.height === h) seen.add(m.fps);
		}
		return Array.from(seen).sort((a, b) => b - a);
	});

	const cameraPixelFormats = $derived.by(() => {
		if (!selectedCamera || !selectedResolution) return [];
		const [w, h] = selectedResolution.split('x').map(Number);
		const seen = new Set<string>();
		for (const m of selectedCamera.modes) {
			if (m.width === w && m.height === h && m.fps === selectedFps) {
				seen.add(m.pixelFormat);
			}
		}
		return Array.from(seen);
	});

	let wasOpen = false;

	$effect(() => {
		if (open && !wasOpen) {
			createSourceError = null;
			sourceName = '';
			filePath = '';
			httpUrl = '';
			sourceWidth = 0;
			sourceHeight = 0;
		}
		wasOpen = open;
	});

	$effect(() => {
		if (open && createSourceType === 'camera' && untrack(() => cameras.length === 0 && !loadingCameras)) {
			refreshCameras();
		}
	});

	async function refreshCameras() {
		loadingCameras = true;
		try {
			const res = await fetch('/api/cameras');
			if (res.ok) {
				const data = await res.json();
				cameras = data.cameras ?? [];
				if (cameras.length > 0) {
					selectCameraDevice(cameras[0].dev);
				} else {
					selectedCameraDev = null;
				}
			}
		} finally {
			loadingCameras = false;
		}
	}

	function selectCameraDevice(dev: number) {
		selectedCameraDev = dev;
		const cam = cameras.find((c) => c.dev === dev);
		if (!cam) return;
		if (!sourceName.trim()) {
			sourceName = cam.suggestedName;
		}
		if (cam.modes.length > 0) {
			const m = cam.modes[0];
			selectedResolution = `${m.width}x${m.height}`;
			selectedFps = m.fps;
			selectedPixelFormat = m.pixelFormat;
		}
	}

	async function handleFileUpload(ev: Event) {
		const input = ev.currentTarget as HTMLInputElement;
		const file = input.files?.[0];
		if (!file) return;
		uploadingFile = true;
		createSourceError = null;
		try {
			const form = new FormData();
			form.append('file', file);
			const res = await fetch('/api/sources/upload', { method: 'POST', body: form });
			const data = await res.json();
			if (!res.ok) {
				createSourceError = data.error ?? 'Failed to upload file';
				return;
			}
			filePath = data.path;
			if (!sourceName.trim() && data.suggestedName) {
				sourceName = data.suggestedName;
			}
		} catch (err) {
			createSourceError = String(err);
		} finally {
			uploadingFile = false;
		}
	}

	async function submitCreateSource(ev: SubmitEvent) {
		ev.preventDefault();
		creatingSource = true;
		createSourceError = null;
		try {
			let payload: Record<string, unknown> = {
				type: createSourceType,
				name: sourceName.trim(),
				select: selectOnCreate
			};

			if (createSourceType === 'image' || createSourceType === 'video') {
				payload.path = filePath.trim();
				payload.width = sourceWidth;
				payload.height = sourceHeight;
			} else if (createSourceType === 'http') {
				payload.url = httpUrl.trim();
			} else if (createSourceType === 'camera') {
				if (selectedCameraDev === null) {
					createSourceError = 'No camera selected';
					return;
				}
				const [w, h] = selectedResolution.split('x').map(Number);
				payload.dev = selectedCameraDev;
				payload.exactPortMatch = exactPortMatch;
				payload.width = w || 640;
				payload.height = h || 480;
				payload.fps = selectedFps;
				payload.pixelFormat = selectedPixelFormat;
			}

			const res = await fetch('/api/sources', {
				method: 'POST',
				headers: { 'Content-Type': 'application/json' },
				body: JSON.stringify(payload)
			});
			const data = await res.json();
			if (!res.ok) {
				createSourceError = data.error ?? 'Failed to create input source';
				return;
			}
			onClose();
		} catch (err) {
			createSourceError = String(err);
		} finally {
			creatingSource = false;
		}
	}
</script>

{#if open}
	<div class="fixed inset-0 z-50 flex items-center justify-center bg-black/70 backdrop-blur-xs p-4">
		<div class="w-full max-w-lg rounded-xl border border-zinc-700 bg-zinc-900 shadow-2xl overflow-hidden">
			<div class="flex items-center justify-between border-b border-zinc-800 px-5 py-3.5">
				<h2 class="text-sm font-semibold text-zinc-100">Create Input Source</h2>
				<button
					type="button"
					onclick={onClose}
					class="text-zinc-400 hover:text-zinc-100 text-sm cursor-pointer"
				>
					✕
				</button>
			</div>

			<!-- Source Type Tabs -->
			<div class="grid grid-cols-4 border-b border-zinc-800 bg-zinc-950/60 text-xs font-medium">
				{#each [
					{ id: 'image', label: 'Image' },
					{ id: 'video', label: 'Video' },
					{ id: 'camera', label: 'Camera' },
					{ id: 'http', label: 'HTTP' }
				] as tab}
					<button
						type="button"
						onclick={() => {
							createSourceType = tab.id as 'image' | 'video' | 'camera' | 'http';
							createSourceError = null;
							if (tab.id === 'camera' && cameras.length === 0) refreshCameras();
						}}
						class="py-2.5 text-center border-b-2 transition cursor-pointer {createSourceType === tab.id
							? 'border-sky-500 text-sky-400 bg-zinc-900'
							: 'border-transparent text-zinc-400 hover:text-zinc-200'}"
					>
						{tab.label}
					</button>
				{/each}
			</div>

			<form onsubmit={submitCreateSource} class="p-5 flex flex-col gap-4 text-sm">
				{#if createSourceType === 'image' || createSourceType === 'video'}
					<div class="flex flex-col gap-1.5">
						<label for="src-file" class="text-xs font-medium text-zinc-400">
							Upload {createSourceType === 'image' ? 'Image' : 'Video'} File
						</label>
						<input
							id="src-file"
							type="file"
							accept={createSourceType === 'image' ? 'image/*' : 'video/*'}
							onchange={handleFileUpload}
							class="block w-full text-xs text-zinc-300 file:mr-3 file:rounded-md file:border file:border-zinc-700 file:bg-zinc-800 file:px-3 file:py-1.5 file:text-xs file:font-medium file:text-zinc-100 hover:file:bg-zinc-700 cursor-pointer"
						/>
						{#if uploadingFile}
							<span class="text-xs text-sky-400">Uploading...</span>
						{/if}
					</div>

					<div class="flex flex-col gap-1.5">
						<label for="src-path" class="text-xs font-medium text-zinc-400">
							Or Server File Path
						</label>
						<input
							id="src-path"
							type="text"
							bind:value={filePath}
							placeholder={createSourceType === 'image' ? 'C:\\path\\to\\image.jpg' : 'C:\\path\\to\\video.mp4'}
							required
							class="rounded-lg border border-zinc-700 bg-zinc-950 px-3 py-2 text-xs font-mono text-zinc-100 focus:border-sky-500 focus:outline-none"
						/>
					</div>

					<div class="grid grid-cols-2 gap-3">
						<div class="flex flex-col gap-1.5">
							<label for="src-w" class="text-xs font-medium text-zinc-400">Width (0 = original)</label>
							<input
								id="src-w"
								type="number"
								min="0"
								bind:value={sourceWidth}
								class="rounded-lg border border-zinc-700 bg-zinc-950 px-3 py-1.5 text-xs font-mono text-zinc-100 focus:border-sky-500 focus:outline-none"
							/>
						</div>
						<div class="flex flex-col gap-1.5">
							<label for="src-h" class="text-xs font-medium text-zinc-400">Height (0 = original)</label>
							<input
								id="src-h"
								type="number"
								min="0"
								bind:value={sourceHeight}
								class="rounded-lg border border-zinc-700 bg-zinc-950 px-3 py-1.5 text-xs font-mono text-zinc-100 focus:border-sky-500 focus:outline-none"
							/>
						</div>
					</div>
				{:else if createSourceType === 'http'}
					<div class="flex flex-col gap-1.5">
						<label for="http-url" class="text-xs font-medium text-zinc-400">MJPEG / HTTP Stream URL</label>
						<input
							id="http-url"
							type="url"
							bind:value={httpUrl}
							placeholder="http://192.168.1.50:1181/stream.mjpg"
							required
							class="rounded-lg border border-zinc-700 bg-zinc-950 px-3 py-2 text-xs font-mono text-zinc-100 focus:border-sky-500 focus:outline-none"
						/>
					</div>
				{:else if createSourceType === 'camera'}
					<div class="flex flex-col gap-1.5">
						<div class="flex items-center justify-between">
							<label for="cam-dev" class="text-xs font-medium text-zinc-400">USB Camera</label>
							<button
								type="button"
								onclick={refreshCameras}
								disabled={loadingCameras}
								class="text-[11px] text-sky-400 hover:text-sky-300 cursor-pointer disabled:opacity-50"
							>
								{loadingCameras ? 'Scanning...' : 'Refresh'}
							</button>
						</div>
						{#if cameras.length === 0}
							<div class="rounded-lg border border-zinc-800 bg-zinc-950 px-3 py-2 text-xs text-zinc-500">
								{loadingCameras ? 'Scanning USB cameras...' : 'No USB cameras detected'}
							</div>
						{:else}
							<select
								id="cam-dev"
								value={selectedCameraDev ?? ''}
								onchange={(e) => selectCameraDevice(Number(e.currentTarget.value))}
								class="rounded-lg border border-zinc-700 bg-zinc-950 px-3 py-2 text-xs text-zinc-100 focus:border-sky-500 focus:outline-none"
							>
								{#each cameras as cam}
									<option value={cam.dev}>{cam.name} (dev {cam.dev})</option>
								{/each}
							</select>
						{/if}
					</div>

					{#if selectedCamera && selectedCamera.modes.length > 0}
						<div class="grid grid-cols-3 gap-2">
							<div class="flex flex-col gap-1">
								<label for="cam-res" class="text-[11px] text-zinc-400">Resolution</label>
								<select
									id="cam-res"
									bind:value={selectedResolution}
									class="rounded-lg border border-zinc-700 bg-zinc-950 px-2 py-1.5 text-xs text-zinc-100"
								>
									{#each cameraResolutions as res}
										<option value={res}>{res}</option>
									{/each}
								</select>
							</div>
							<div class="flex flex-col gap-1">
								<label for="cam-fps" class="text-[11px] text-zinc-400">FPS</label>
								<select
									id="cam-fps"
									bind:value={selectedFps}
									class="rounded-lg border border-zinc-700 bg-zinc-950 px-2 py-1.5 text-xs text-zinc-100"
								>
									{#each cameraFpsOptions as fps}
										<option value={fps}>{fps}</option>
									{/each}
								</select>
							</div>
							<div class="flex flex-col gap-1">
								<label for="cam-pf" class="text-[11px] text-zinc-400">Format</label>
								<select
									id="cam-pf"
									bind:value={selectedPixelFormat}
									class="rounded-lg border border-zinc-700 bg-zinc-950 px-2 py-1.5 text-xs text-zinc-100"
								>
									{#each cameraPixelFormats as pf}
										<option value={pf}>{pf}</option>
									{/each}
								</select>
							</div>
						</div>
					{/if}

					<label class="flex items-center gap-2 text-xs text-zinc-300 cursor-pointer">
						<input type="checkbox" bind:checked={exactPortMatch} class="accent-sky-500" />
						Match to exact USB port
					</label>
				{/if}

				<div class="flex flex-col gap-1.5">
					<label for="src-name" class="text-xs font-medium text-zinc-400">Source Name</label>
					<input
						id="src-name"
						type="text"
						bind:value={sourceName}
						placeholder="Auto-generated if empty"
						class="rounded-lg border border-zinc-700 bg-zinc-950 px-3 py-2 text-xs text-zinc-100 focus:border-sky-500 focus:outline-none"
					/>
				</div>

				<label class="flex items-center gap-2 text-xs text-zinc-300 cursor-pointer">
					<input type="checkbox" bind:checked={selectOnCreate} class="accent-sky-500" />
					Switch to this source immediately
				</label>

				{#if createSourceError}
					<div class="rounded-lg border border-rose-800 bg-rose-950/60 px-3 py-2 text-xs text-rose-300">
						{createSourceError}
					</div>
				{/if}

				<div class="flex justify-end gap-2 pt-2 border-t border-zinc-800">
					<button
						type="button"
						onclick={onClose}
						class="rounded-lg border border-zinc-700 bg-zinc-800 px-3.5 py-1.5 text-xs font-medium text-zinc-200 hover:bg-zinc-700 cursor-pointer"
					>
						Cancel
					</button>
					<button
						type="submit"
						disabled={creatingSource || uploadingFile || (createSourceType === 'camera' && selectedCameraDev === null)}
						class="rounded-lg bg-sky-600 px-4 py-1.5 text-xs font-medium text-white hover:bg-sky-500 disabled:opacity-50 cursor-pointer"
					>
						{creatingSource ? 'Creating...' : 'Create Source'}
					</button>
				</div>
			</form>
		</div>
	</div>
{/if}
