<script lang="ts">
	import { dismissToast, getToasts } from '../toast.svelte';

	const items = $derived(getToasts());
</script>

{#if items.length > 0}
	<div class="fixed bottom-4 right-4 z-[70] flex flex-col gap-2 max-w-sm w-full pointer-events-none">
		{#each items as toast (toast.id)}
			<div
				class="pointer-events-auto rounded-lg border px-3.5 py-2.5 text-xs shadow-xl backdrop-blur-xs flex items-center gap-2.5 {toast.tone ===
				'success'
					? 'border-emerald-700/70 bg-emerald-950/90 text-emerald-200'
					: toast.tone === 'error'
						? 'border-rose-700/70 bg-rose-950/90 text-rose-200'
						: 'border-sky-700/70 bg-zinc-900/95 text-zinc-100'}"
			>
				{#if toast.spinning}
					<span class="h-2.5 w-2.5 rounded-full border-2 border-sky-400 border-t-transparent animate-spin shrink-0"></span>
				{/if}
				<span class="flex-1 leading-snug">{toast.message}</span>
				<button
					type="button"
					onclick={() => dismissToast(toast.id)}
					aria-label="Dismiss notification"
					class="text-zinc-400 hover:text-zinc-100 cursor-pointer shrink-0"
				>
					✕
				</button>
			</div>
		{/each}
	</div>
{/if}
