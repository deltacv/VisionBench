<script lang="ts">
	import type { Status } from '../types';

	interface Props {
		status: Status | null;
		streamUrl: string;
		copiedStreamUrl: boolean;
		onToggleOverlay: () => void;
		onCopyUrl: () => void;
		onReload: () => void;
		onTogglePause: () => void;
	}

	let {
		status,
		streamUrl,
		copiedStreamUrl,
		onToggleOverlay,
		onCopyUrl,
		onReload,
		onTogglePause
	}: Props = $props();

	let container: HTMLElement | null = $state(null);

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
	class="lg:col-span-8 flex flex-col rounded-xl border border-zinc-800 bg-zinc-900 overflow-hidden shadow-lg min-h-0"
>
	<div class="flex flex-wrap items-center justify-between gap-2 border-b border-zinc-800 px-4 py-2 bg-zinc-900/95">
		<div class="flex items-center gap-2 min-w-0">
			<span class="text-xs font-semibold uppercase tracking-wider text-zinc-400">Stream</span>
			<span class="text-zinc-700">•</span>
			<span class="text-xs font-mono text-zinc-200 truncate max-w-[240px]">
				{status?.activePipeline || 'No Pipeline'}
			</span>
			{#if status?.paused}
				<span class="rounded bg-amber-500/15 border border-amber-500/30 px-1.5 py-0.5 text-[10px] font-medium text-amber-300">
					Paused
				</span>
			{/if}
		</div>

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
				onclick={onReload}
				class="rounded-md border border-zinc-700 bg-zinc-800 px-2.5 py-1 text-xs text-zinc-200 hover:bg-zinc-700 transition cursor-pointer"
			>
				Reload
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
	</div>

	<div class="relative flex-1 bg-black flex items-center justify-center min-h-[360px] p-2 overflow-hidden">
		{#if streamUrl}
			<img
				src={streamUrl}
				alt="VisionBench MJPEG Stream"
				class="max-h-full max-w-full w-auto h-auto object-contain rounded"
			/>
		{:else}
			<p class="text-sm text-zinc-500">Waiting for stream...</p>
		{/if}
	</div>
</section>
