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
	<div class="fixed inset-0 z-[80] flex items-center justify-center bg-black/75 backdrop-blur-xs p-4">
		<div class="w-full max-w-md rounded-lg border border-zinc-800 border-t-2 border-t-amber-500/80 bg-zinc-900 shadow-2xl overflow-hidden">
			<div class="flex items-start gap-3 border-b border-zinc-800/80 px-5 py-4">
				<svg
					class="mt-0.5 h-4 w-4 shrink-0 text-amber-400"
					viewBox="0 0 24 24"
					fill="none"
					stroke="currentColor"
					stroke-width="2"
					stroke-linecap="round"
					stroke-linejoin="round"
					aria-hidden="true"
				>
					<path d="m21.73 18-8-14a2 2 0 0 0-3.48 0l-8 14A2 2 0 0 0 4 21h16a2 2 0 0 0 1.73-3Z" />
					<path d="M12 9v4" />
					<path d="M12 17h.01" />
				</svg>
				<div class="min-w-0">
					<div class="text-[11px] font-medium uppercase tracking-wider text-amber-400/90">
						Plugin Security Request
					</div>
					<h2 class="text-sm font-semibold text-zinc-100">SuperAccess Requested</h2>
				</div>
			</div>

			<div class="px-5 py-4 space-y-3.5">
				<div class="border-b border-zinc-800/70 pb-3 space-y-1">
					<div class="text-xs font-medium text-zinc-100 break-words">{prompt.pluginName}</div>
					{#if prompt.authorityName && !prompt.untrusted}
						<div class="text-[11px] text-emerald-400">
							Digitally signed by {prompt.authorityName}
						</div>
					{:else}
						<div class="text-[11px] font-medium text-rose-400">
							Unsigned / Untrusted Plugin
						</div>
					{/if}
				</div>

				<p class="text-xs text-zinc-300 leading-relaxed">
					This plugin is requesting unrestricted host access (<span class="font-medium text-zinc-100">SuperAccess</span>) to run external
					processes, network sockets, or access files outside its sandbox.
				</p>

				{#if prompt.reason}
					<blockquote class="border-l-2 border-amber-500/45 pl-3 py-0.5 text-xs text-zinc-400 leading-relaxed">
						"{prompt.reason}"
					</blockquote>
				{/if}

				<div class="flex justify-end gap-2 pt-3 border-t border-zinc-800/80">
					<button
						type="button"
						disabled={busy}
						onclick={() => handleDecision(false)}
						class="rounded-md border border-zinc-700 bg-zinc-800/80 px-3.5 py-1.5 text-xs font-medium text-zinc-200 hover:bg-zinc-800 cursor-pointer disabled:opacity-50"
					>
						Deny
					</button>
					<button
						type="button"
						disabled={busy}
						onclick={() => handleDecision(true)}
						class="rounded-md bg-amber-600/90 px-3.5 py-1.5 text-xs font-medium text-white hover:bg-amber-600 cursor-pointer disabled:opacity-50"
					>
						{busy ? 'Applying...' : 'Allow SuperAccess'}
					</button>
				</div>
			</div>
		</div>
	</div>
{/if}
