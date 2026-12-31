<script lang="ts">
	import { untrack } from 'svelte';
	import type { WorkspaceRecoveryItemInfo } from '../types';

	let {
		items,
		onRecover,
		onDiscardAll,
		onDismiss
	}: {
		items: WorkspaceRecoveryItemInfo[];
		onRecover: (ids: string[]) => Promise<void>;
		onDiscardAll: () => Promise<void>;
		onDismiss: () => void;
	} = $props();

	let selected = $state<Record<string, boolean>>({});
	let busy = $state(false);

	$effect(() => {
		const prev = untrack(() => selected);
		const next: Record<string, boolean> = {};
		for (const item of items) {
			next[item.id] = prev[item.id] ?? true;
		}
		selected = next;
	});

	const selectedIds = $derived(
		items.filter((i) => selected[i.id] ?? true).map((i) => i.id)
	);

	function formatDate(ts: number): string {
		if (!ts) return '';
		try {
			return new Date(ts).toLocaleString();
		} catch {
			return '';
		}
	}

	async function handleRecover() {
		if (selectedIds.length === 0 || busy) return;
		busy = true;
		try {
			await onRecover(selectedIds);
		} finally {
			busy = false;
		}
	}

	async function handleDiscardAll() {
		if (busy) return;
		busy = true;
		try {
			await onDiscardAll();
		} finally {
			busy = false;
		}
	}
</script>

{#if items.length > 0}
	<div class="fixed inset-0 z-[75] flex items-center justify-center bg-black/75 backdrop-blur-xs p-4">
		<div class="w-full max-w-md rounded-lg border border-zinc-800 border-t-2 border-t-sky-500/80 bg-zinc-900 shadow-2xl overflow-hidden">
			<div class="border-b border-zinc-800/80 px-5 py-4">
				<div class="text-[11px] font-medium uppercase tracking-wider text-sky-400/90">
					Unsaved Recovery
				</div>
				<h2 class="text-sm font-semibold text-zinc-100 mt-0.5">
					Recover Unsaved Changes
				</h2>
				<p class="text-xs text-zinc-400 mt-1">
					Unsaved recovery snapshots were found for this workspace. Select which items to restore.
				</p>
			</div>

			<div class="px-5 py-3 max-h-[45vh] overflow-y-auto divide-y divide-zinc-800/70">
				{#each items as item (item.id)}
					<label class="flex items-start gap-3 py-2.5 cursor-pointer select-none">
						<input
							type="checkbox"
							checked={selected[item.id] ?? true}
							onchange={(e) => {
								selected = { ...selected, [item.id]: e.currentTarget.checked };
							}}
							class="mt-0.5 h-3.5 w-3.5 rounded border-zinc-700 bg-zinc-950 accent-sky-500 cursor-pointer"
						/>
						<div class="min-w-0 flex-1">
							<div class="text-xs font-medium text-zinc-100 truncate">{item.label}</div>
							<div class="text-[11px] text-zinc-400 truncate font-mono">{item.path}</div>
							{#if item.timestampMs}
								<div class="text-[10px] text-zinc-500 mt-0.5">{formatDate(item.timestampMs)}</div>
							{/if}
						</div>
					</label>
				{/each}
			</div>

			<div class="flex items-center justify-between gap-2 border-t border-zinc-800/80 px-5 py-3">
				<button
					type="button"
					disabled={busy}
					onclick={handleDiscardAll}
					class="rounded-md border border-rose-800/60 bg-rose-950/40 px-3 py-1.5 text-xs font-medium text-rose-300 hover:bg-rose-900/50 cursor-pointer disabled:opacity-50"
				>
					Discard All
				</button>
				<div class="flex items-center gap-2">
					<button
						type="button"
						disabled={busy}
						onclick={onDismiss}
						class="rounded-md border border-zinc-700 bg-zinc-800/80 px-3 py-1.5 text-xs font-medium text-zinc-300 hover:bg-zinc-800 cursor-pointer disabled:opacity-50"
					>
						Later
					</button>
					<button
						type="button"
						disabled={busy || selectedIds.length === 0}
						onclick={handleRecover}
						class="rounded-md bg-sky-600 px-3.5 py-1.5 text-xs font-medium text-white hover:bg-sky-500 cursor-pointer disabled:opacity-50"
					>
						{busy ? 'Recovering...' : `Recover (${selectedIds.length})`}
					</button>
				</div>
			</div>
		</div>
	</div>
{/if}
