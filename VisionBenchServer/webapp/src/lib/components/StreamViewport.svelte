<script lang="ts">
	import type { Status } from '../types';

	interface Props {
		status: Status | null;
		wsConnected: boolean;
		streamUrl: string;
		copiedStreamUrl: boolean;
		compact?: boolean;
		onToggleOverlay: () => void;
		onCopyUrl: () => void;
		onReload: () => void;
		onTogglePause: () => void;
	}

	let {
		status,
		wsConnected,
		streamUrl,
		copiedStreamUrl,
		compact = false,
		onToggleOverlay,
		onCopyUrl,
		onReload,
		onTogglePause
	}: Props = $props();

	let container: HTMLElement | null = $state(null);
	let imgEl: HTMLImageElement | undefined = $state();
	let showMenu = $state(false);
	let streamLoaded = $state(false);

	$effect(() => {
		// Reset loaded state whenever streamUrl changes
		void streamUrl;
		streamLoaded = false;
	});

	$effect(() => {
		if (!wsConnected || !streamUrl || streamLoaded) return;
		const timer = setInterval(() => {
			if (!streamLoaded || !imgEl || imgEl.naturalWidth === 0) {
				onReload();
			}
		}, 2000);
		return () => clearInterval(timer);
	});

	function toggleFullscreen() {
		if (!container) return;
		if (document.fullscreenElement) {
			document.exitFullscreen();
		} else {
			container.requestFullscreen();
		}
	}
</script>

<section
	bind:this={container}
	class="flex-1 flex flex-col rounded-xl border border-zinc-800 bg-zinc-900 overflow-hidden shadow-lg min-h-0"
>
	<div
		class="flex items-center justify-between gap-2 border-b border-zinc-800 bg-zinc-900/95 {compact
			? 'px-3 py-1.5'
			: 'flex-wrap px-4 py-2'}"
	>
		<div class="flex items-center gap-2 min-w-0">
			{#if !compact}
				<span class="text-xs font-semibold uppercase tracking-wider text-zinc-400">Stream</span>
				<span class="text-zinc-700">•</span>
			{/if}
			<span class="text-xs font-mono text-zinc-200 truncate {compact ? '' : 'max-w-[240px]'}">
				{status?.activePipeline || 'No Pipeline'}
			</span>
			{#if status?.paused}
				<span class="text-zinc-600 shrink-0">·</span>
				<span class="text-[11px] font-medium text-amber-400/90 shrink-0">
					Paused
				</span>
			{/if}
		</div>

		{#if compact}
			<div class="flex items-center gap-1.5 shrink-0 relative">
				<button
					type="button"
					onclick={onTogglePause}
					disabled={!status}
					class="rounded-md px-2.5 py-1 text-[11px] font-medium transition cursor-pointer disabled:opacity-50 {status?.paused
						? 'bg-emerald-600 hover:bg-emerald-500 text-white'
						: 'bg-amber-600 hover:bg-amber-500 text-white'}"
				>
					{status?.paused ? 'Resume' : 'Pause'}
				</button>
				<button
					type="button"
					onclick={() => (showMenu = !showMenu)}
					title="Stream options"
					class="rounded-md border border-zinc-700 bg-zinc-800 px-2 py-1 text-[11px] font-semibold text-zinc-200 hover:bg-zinc-700 transition cursor-pointer"
				>
					⋯
				</button>

				{#if showMenu}
					<button
						type="button"
						aria-label="Close stream menu"
						onclick={() => (showMenu = false)}
						class="fixed inset-0 z-30 cursor-default"
					></button>
					<div class="absolute right-0 top-full mt-1.5 w-44 rounded-lg border border-zinc-700 bg-zinc-900 shadow-xl z-40 py-1 text-xs">
						<button
							type="button"
							disabled={!status}
							onclick={() => {
								showMenu = false;
								onToggleOverlay();
							}}
							class="w-full text-left px-3 py-1.5 text-zinc-200 hover:bg-zinc-800 disabled:opacity-50 cursor-pointer flex items-center justify-between"
						>
							<span>Overlay</span>
							<span class="text-[10px] font-mono {status?.overlay ? 'text-sky-400' : 'text-zinc-500'}">
								{status?.overlay ? 'ON' : 'OFF'}
							</span>
						</button>
						<button
							type="button"
							disabled={!streamUrl}
							onclick={() => {
								showMenu = false;
								onCopyUrl();
							}}
							class="w-full text-left px-3 py-1.5 text-zinc-200 hover:bg-zinc-800 disabled:opacity-50 cursor-pointer"
						>
							{copiedStreamUrl ? 'Copied!' : 'Copy Stream URL'}
						</button>
						<button
							type="button"
							onclick={() => {
								showMenu = false;
								toggleFullscreen();
							}}
							class="w-full text-left px-3 py-1.5 text-zinc-200 hover:bg-zinc-800 cursor-pointer"
						>
							Fullscreen
						</button>
					</div>
				{/if}
			</div>
		{:else}
			<div class="flex items-center gap-1.5">
				<button
					type="button"
					onclick={onToggleOverlay}
					disabled={!status}
					title="Toggle Skia/Canvas onDrawFrame overlay"
					class="rounded-md border px-2.5 py-1 text-xs transition cursor-pointer disabled:opacity-50 {status?.overlay
						? 'border-sky-500/40 bg-sky-500/10 text-sky-300 hover:bg-sky-500/20'
						: 'border-zinc-700 bg-zinc-800 text-zinc-300 hover:bg-zinc-700'}"
				>
					Overlay {status?.overlay ? 'On' : 'Off'}
				</button>
				<button
					type="button"
					onclick={onCopyUrl}
					disabled={!streamUrl}
					class="rounded-md border border-zinc-700 bg-zinc-800 px-2.5 py-1 text-xs text-zinc-200 hover:bg-zinc-700 transition cursor-pointer disabled:opacity-50"
				>
					{copiedStreamUrl ? 'Copied!' : 'Copy URL'}
				</button>
				<button
					type="button"
					onclick={toggleFullscreen}
					class="rounded-md border border-zinc-700 bg-zinc-800 px-2.5 py-1 text-xs text-zinc-200 hover:bg-zinc-700 transition cursor-pointer"
				>
					Fullscreen
				</button>
				<button
					type="button"
					onclick={onTogglePause}
					disabled={!status}
					class="rounded-md px-3 py-1 text-xs font-medium transition cursor-pointer disabled:opacity-50 {status?.paused
						? 'bg-emerald-600 hover:bg-emerald-500 text-white'
						: 'bg-amber-600 hover:bg-amber-500 text-white'}"
				>
					{status?.paused ? 'Resume' : 'Pause'}
				</button>
			</div>
		{/if}
	</div>

	<div class="relative flex-1 bg-black flex items-center justify-center p-2 overflow-hidden {compact ? 'min-h-0' : 'min-h-[360px]'}">
		{#if streamUrl}
			<img
				bind:this={imgEl}
				src={streamUrl}
				alt="VisionBench MJPEG Stream"
				onload={() => {
					if (imgEl && imgEl.naturalWidth > 0) {
						streamLoaded = true;
					}
				}}
				onerror={() => {
					streamLoaded = false;
				}}
				class="max-h-full max-w-full w-auto h-auto object-contain rounded"
			/>
		{:else}
			<p class="text-sm text-zinc-500">Waiting for stream...</p>
		{/if}
	</div>
</section>
