<script lang="ts">
	import type { SuperAccessPromptInfo } from '../types';

	interface Props {
		prompt: SuperAccessPromptInfo | null;
		onRespond: (id: number, granted: boolean) => Promise<void>;
	}

	let { prompt, onRespond }: Props = $props();
	let busy = $state(false);

	async function handleDecision(granted: boolean) {
		if (!prompt) return;
		busy = true;
		try {
			await onRespond(prompt.id, granted);
		} finally {
			busy = false;
		}
	}
</script>

{#if prompt}
	<div class="fixed inset-0 z-[80] flex items-center justify-center bg-black/80 backdrop-blur-xs p-4">
		<div class="w-full max-w-md rounded-xl border border-amber-700/60 bg-zinc-900 shadow-2xl overflow-hidden">
			<div class="flex items-center gap-3 border-b border-zinc-800 px-5 py-3.5 bg-amber-950/25">
				<div class="h-8 w-8 rounded-lg bg-amber-500/15 border border-amber-500/40 flex items-center justify-center text-amber-400 text-sm font-bold">
					!
				</div>
				<div>
					<div class="text-[10px] font-semibold uppercase tracking-wider text-amber-400">
						Plugin Security Request
					</div>
					<h2 class="text-sm font-semibold text-zinc-100">SuperAccess Requested</h2>
				</div>
			</div>

			<div class="p-5 space-y-4">
				<div class="rounded-lg border border-zinc-800 bg-zinc-950/80 p-3.5 space-y-2">
					<div class="text-xs font-semibold text-zinc-100">{prompt.pluginName}</div>
					{#if prompt.authorityName && !prompt.untrusted}
						<div class="inline-flex items-center gap-1.5 rounded bg-emerald-950/60 border border-emerald-700/50 px-2 py-0.5 text-[11px] text-emerald-300">
							Digitally signed by {prompt.authorityName}
						</div>
					{:else}
						<div class="inline-flex items-center gap-1.5 rounded bg-rose-950/60 border border-rose-700/50 px-2 py-0.5 text-[11px] text-rose-300">
							Unsigned / Untrusted Plugin
						</div>
					{/if}
				</div>

				<p class="text-xs text-zinc-300 leading-relaxed">
					This plugin is requesting unrestricted host access (<strong>SuperAccess</strong>) to run external
					processes, network sockets, or access files outside its sandbox.
				</p>

				{#if prompt.reason}
					<div class="rounded-lg border border-zinc-800 bg-zinc-950 px-3 py-2.5 text-xs text-zinc-300 italic">
						"{prompt.reason}"
					</div>
				{/if}

				<div class="flex justify-end gap-2 pt-2 border-t border-zinc-800">
					<button
						type="button"
						disabled={busy}
						onclick={() => handleDecision(false)}
						class="rounded-lg border border-zinc-700 bg-zinc-800 px-4 py-1.5 text-xs font-medium text-zinc-200 hover:bg-zinc-700 cursor-pointer disabled:opacity-50"
					>
						Deny
					</button>
					<button
						type="button"
						disabled={busy}
						onclick={() => handleDecision(true)}
						class="rounded-lg bg-amber-600 px-4 py-1.5 text-xs font-medium text-white hover:bg-amber-500 cursor-pointer disabled:opacity-50"
					>
						{busy ? 'Applying...' : 'Allow SuperAccess'}
					</button>
				</div>
			</div>
		</div>
	</div>
{/if}
