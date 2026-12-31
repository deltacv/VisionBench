<script lang="ts">
	import type { ConfigData } from '../types';

	let {
		open,
		onClose
	}: {
		open: boolean;
		onClose: () => void;
	} = $props();

	let configData = $state<ConfigData | null>(null);
	let savingConfig = $state(false);
	let settingsError = $state<string | null>(null);

	$effect(() => {
		if (open) {
			loadConfig();
		}
	});

	async function loadConfig() {
		settingsError = null;
		try {
			const res = await fetch('/api/config');
			if (res.ok) {
				configData = await res.json();
			} else {
				settingsError = 'Failed to load configuration';
			}
		} catch {
			settingsError = 'Network error loading configuration';
		}
	}

	async function saveSettings(ev: SubmitEvent) {
		ev.preventDefault();
		if (!configData) return;
		savingConfig = true;
		settingsError = null;
		try {
			const res = await fetch('/api/config', {
				method: 'PATCH',
				headers: { 'Content-Type': 'application/json' },
				body: JSON.stringify({
					pauseOnImages: configData.pauseOnImages,
					webcamOpenTimeoutSec: configData.webcamOpenTimeoutSec,
					webcamNewFrameTimeoutSec: configData.webcamNewFrameTimeoutSec,
					pipelineTimeout: configData.pipelineTimeout,
					pipelineMaxFps: configData.pipelineMaxFps,
					videoRecordingSize: configData.videoRecordingSize,
					videoRecordingFps: configData.videoRecordingFps,
					autoAcceptSuperAccessOnTrusted: configData.autoAcceptSuperAccessOnTrusted
				})
			});
			if (!res.ok) {
				settingsError = 'Failed to save configuration';
				return;
			}
			onClose();
		} catch (err) {
			settingsError = String(err);
		} finally {
			savingConfig = false;
		}
	}
</script>

{#if open}
	<div class="fixed inset-0 z-50 flex items-center justify-center bg-black/70 backdrop-blur-xs p-4">
		<div class="w-full max-w-lg rounded-xl border border-zinc-700 bg-zinc-900 shadow-2xl overflow-hidden">
			<div class="flex items-center justify-between border-b border-zinc-800 px-5 py-3.5">
				<h2 class="text-sm font-semibold text-zinc-100">Settings</h2>
				<button
					type="button"
					onclick={onClose}
					class="text-zinc-400 hover:text-zinc-100 text-sm cursor-pointer"
				>
					✕
				</button>
			</div>

			{#if configData}
				<form onsubmit={saveSettings} class="p-5 flex flex-col gap-5 text-sm max-h-[80vh] overflow-y-auto">
					<!-- Input Sources -->
					<div class="flex flex-col gap-3">
						<h3 class="text-xs font-semibold uppercase tracking-wider text-zinc-400">Input Sources</h3>
						<label class="flex items-center gap-2 text-xs text-zinc-200 cursor-pointer">
							<input type="checkbox" bind:checked={configData.pauseOnImages} class="accent-sky-500" />
							Pause automatically with Image Sources
						</label>
						<div class="grid grid-cols-2 gap-3">
							<div class="flex flex-col gap-1">
								<label for="cfg-cam-open" class="text-[11px] text-zinc-400">Camera start timeout (s)</label>
								<input
									id="cfg-cam-open"
									type="number"
									step="0.1"
									min="0.1"
									max="60"
									bind:value={configData.webcamOpenTimeoutSec}
									class="rounded-lg border border-zinc-700 bg-zinc-950 px-3 py-1.5 text-xs font-mono text-zinc-100"
								/>
							</div>
							<div class="flex flex-col gap-1">
								<label for="cfg-cam-frame" class="text-[11px] text-zinc-400">New frame timeout (s)</label>
								<input
									id="cfg-cam-frame"
									type="number"
									step="0.1"
									min="0.1"
									max="60"
									bind:value={configData.webcamNewFrameTimeoutSec}
									class="rounded-lg border border-zinc-700 bg-zinc-950 px-3 py-1.5 text-xs font-mono text-zinc-100"
								/>
							</div>
						</div>
					</div>

					<!-- Processing -->
					<div class="flex flex-col gap-3 border-t border-zinc-800 pt-4">
						<h3 class="text-xs font-semibold uppercase tracking-wider text-zinc-400">Processing</h3>
						<div class="grid grid-cols-2 gap-3">
							<div class="flex flex-col gap-1">
								<label for="cfg-max-fps" class="text-[11px] text-zinc-400">Pipeline Max FPS</label>
								<select
									id="cfg-max-fps"
									bind:value={configData.pipelineMaxFps}
									class="rounded-lg border border-zinc-700 bg-zinc-950 px-2.5 py-1.5 text-xs text-zinc-100"
								>
									{#each configData.options.pipelineFps as opt}
										<option value={opt.name}>{opt.label}</option>
									{/each}
								</select>
							</div>
							<div class="flex flex-col gap-1">
								<label for="cfg-timeout" class="text-[11px] text-zinc-400">Pipeline Process Timeout</label>
								<select
									id="cfg-timeout"
									bind:value={configData.pipelineTimeout}
									class="rounded-lg border border-zinc-700 bg-zinc-950 px-2.5 py-1.5 text-xs text-zinc-100"
								>
									{#each configData.options.pipelineTimeout as opt}
										<option value={opt.name}>{opt.label}</option>
									{/each}
								</select>
							</div>
						</div>

						<div class="grid grid-cols-3 gap-2">
							<div class="flex flex-col gap-1">
								<label for="cfg-rec-w" class="text-[11px] text-zinc-400">Rec Width</label>
								<input
									id="cfg-rec-w"
									type="number"
									min="16"
									bind:value={configData.videoRecordingSize.width}
									class="rounded-lg border border-zinc-700 bg-zinc-950 px-2.5 py-1.5 text-xs font-mono text-zinc-100"
								/>
							</div>
							<div class="flex flex-col gap-1">
								<label for="cfg-rec-h" class="text-[11px] text-zinc-400">Rec Height</label>
								<input
									id="cfg-rec-h"
									type="number"
									min="16"
									bind:value={configData.videoRecordingSize.height}
									class="rounded-lg border border-zinc-700 bg-zinc-950 px-2.5 py-1.5 text-xs font-mono text-zinc-100"
								/>
							</div>
							<div class="flex flex-col gap-1">
								<label for="cfg-rec-fps" class="text-[11px] text-zinc-400">Rec FPS</label>
								<select
									id="cfg-rec-fps"
									bind:value={configData.videoRecordingFps}
									class="rounded-lg border border-zinc-700 bg-zinc-950 px-2 py-1.5 text-xs text-zinc-100"
								>
									{#each configData.options.pipelineFps as opt}
										<option value={opt.name}>{opt.label}</option>
									{/each}
								</select>
							</div>
						</div>
					</div>

					<!-- Workspace / Security -->
					<div class="flex flex-col gap-2.5 border-t border-zinc-800 pt-4">
						<h3 class="text-xs font-semibold uppercase tracking-wider text-zinc-400">Workspace</h3>
						<div class="rounded-lg border border-zinc-800 bg-zinc-950 px-3 py-2 text-[11px] font-mono text-zinc-400 truncate" title={configData.workspacePath}>
							{configData.workspacePath}
						</div>
						<label class="flex items-center gap-2 text-xs text-zinc-200 cursor-pointer">
							<input type="checkbox" bind:checked={configData.autoAcceptSuperAccessOnTrusted} class="accent-sky-500" />
							Auto-accept SuperAccess on trusted plugins
						</label>
					</div>

					{#if settingsError}
						<div class="rounded-lg border border-rose-800 bg-rose-950/60 px-3 py-2 text-xs text-rose-300">
							{settingsError}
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
							disabled={savingConfig}
							class="rounded-lg bg-sky-600 px-4 py-1.5 text-xs font-medium text-white hover:bg-sky-500 disabled:opacity-50 cursor-pointer"
						>
							{savingConfig ? 'Saving...' : 'Save Settings'}
						</button>
					</div>
				</form>
			{:else}
				<div class="p-6 text-xs text-zinc-400">
					{settingsError ?? 'Loading configuration...'}
				</div>
			{/if}
		</div>
	</div>
{/if}
