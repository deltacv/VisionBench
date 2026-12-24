<script lang="ts">
	import type { WorkspaceActionInfo } from '../types';

	interface Props {
		action: WorkspaceActionInfo | null;
		endpoint?: string;
		onClose: () => void;
		onCompleted?: (message?: string | null, openUrl?: string | null) => void;
	}

	let { action, endpoint = '/api/workspace/action', onClose, onCompleted }: Props = $props();

	let values = $state<Record<string, string | number | boolean>>({});
	let files = $state<Record<string, File | null>>({});
	let busy = $state(false);
	let error = $state<string | null>(null);

	$effect(() => {
		if (!action) return;
		const nextValues: Record<string, string | number | boolean> = {};
		for (const f of action.fields ?? []) {
			if (f.type === 'checkbox') {
				nextValues[f.id] = Boolean(f.defaultValue);
			} else if (f.type === 'number') {
				nextValues[f.id] = typeof f.defaultValue === 'number' ? f.defaultValue : 0;
			} else if (f.type === 'select') {
				nextValues[f.id] =
					typeof f.defaultValue === 'string' && f.defaultValue
						? f.defaultValue
						: (f.options?.[0]?.value ?? '');
			} else if (f.type === 'text' || f.type === 'textarea') {
				nextValues[f.id] = typeof f.defaultValue === 'string' ? f.defaultValue : '';
			}
		}
		values = nextValues;
		files = {};
		error = null;
	});

	async function submitForm(e: SubmitEvent) {
		e.preventDefault();
		if (!action) return;

		busy = true;
		error = null;
		try {
			const hasFile = (action.fields ?? []).some((f) => f.type === 'file');
			let res: Response;
			if (hasFile) {
				const form = new FormData();
				form.append('id', action.id);
				form.append('inputs', JSON.stringify(values));
				for (const f of action.fields ?? []) {
					if (f.type === 'file' && files[f.id]) {
						form.append(f.id, files[f.id]!);
					}
				}
				res = await fetch(endpoint, { method: 'POST', body: form });
			} else {
				res = await fetch(endpoint, {
					method: 'POST',
					headers: { 'Content-Type': 'application/json' },
					body: JSON.stringify({ id: action.id, inputs: values })
				});
			}

			const data = await res.json().catch(() => ({}));
			if (!res.ok) {
				error = data.error ?? 'Action failed';
				return;
			}
			onCompleted?.(data.message ?? null, data.openUrl ?? null);
			onClose();
		} finally {
			busy = false;
		}
	}
</script>

{#if action}
	<div class="fixed inset-0 z-[60] flex items-center justify-center bg-black/75 backdrop-blur-xs p-4">
		<div class="w-full max-w-md rounded-xl border border-zinc-700 bg-zinc-900 shadow-2xl overflow-hidden">
			<div class="flex items-center justify-between border-b border-zinc-800 px-5 py-3.5">
				<div>
					<div class="text-[10px] font-semibold uppercase tracking-wider text-sky-400">{action.owner}</div>
					<h2 class="text-sm font-semibold text-zinc-100">{action.title}</h2>
				</div>
				<button
					type="button"
					onclick={onClose}
					class="text-zinc-400 hover:text-zinc-200 text-sm px-2 py-1 cursor-pointer"
				>
					✕
				</button>
			</div>

			<form onsubmit={submitForm} class="p-5 space-y-4">
				{#if action.description}
					<p class="text-xs text-zinc-400 leading-relaxed">{action.description}</p>
				{/if}

				{#if action.confirmMessage}
					<div
						class="rounded-lg border px-3 py-2.5 text-xs {action.destructive
							? 'border-rose-800/70 bg-rose-950/50 text-rose-200'
							: 'border-amber-800/70 bg-amber-950/40 text-amber-200'}"
					>
						{action.confirmMessage}
					</div>
				{/if}

				{#if error}
					<div class="rounded-lg border border-rose-800 bg-rose-950/60 px-3 py-2 text-xs text-rose-300">
						{error}
					</div>
				{/if}

				{#each action.fields ?? [] as field (field.id)}
					<div>
						{#if field.type === 'checkbox'}
							<label class="flex items-center gap-2.5 text-xs text-zinc-200 cursor-pointer">
								<input
									type="checkbox"
									checked={Boolean(values[field.id])}
									onchange={(e) => (values = { ...values, [field.id]: e.currentTarget.checked })}
									class="h-4 w-4 rounded border-zinc-700 bg-zinc-950 accent-sky-500"
								/>
								<span>{field.label}</span>
							</label>
						{:else if field.type === 'select'}
							<label for="act-{field.id}" class="block text-xs font-medium text-zinc-300 mb-1">
								{field.label}
							</label>
							<select
								id="act-{field.id}"
								required={field.required}
								value={String(values[field.id] ?? '')}
								onchange={(e) => (values = { ...values, [field.id]: e.currentTarget.value })}
								class="w-full rounded-lg border border-zinc-700 bg-zinc-950 px-3 py-2 text-xs text-zinc-100 focus:outline-none focus:border-sky-500"
							>
								{#each field.options ?? [] as opt (opt.value)}
									<option value={opt.value}>{opt.label}</option>
								{/each}
							</select>
						{:else if field.type === 'number'}
							<label for="act-{field.id}" class="block text-xs font-medium text-zinc-300 mb-1">
								{field.label}
							</label>
							<input
								id="act-{field.id}"
								type="number"
								required={field.required}
								min={field.min ?? undefined}
								max={field.max ?? undefined}
								step={field.integerOnly ? 1 : (field.step ?? 'any')}
								value={Number(values[field.id] ?? 0)}
								oninput={(e) => (values = { ...values, [field.id]: Number(e.currentTarget.value) })}
								class="w-full rounded-lg border border-zinc-700 bg-zinc-950 px-3 py-2 text-xs font-mono text-zinc-100 focus:outline-none focus:border-sky-500"
							/>
						{:else if field.type === 'textarea'}
							<label for="act-{field.id}" class="block text-xs font-medium text-zinc-300 mb-1">
								{field.label}
							</label>
							<textarea
								id="act-{field.id}"
								required={field.required}
								rows={field.rows ?? 4}
								minlength={field.minLength && field.minLength > 0 ? field.minLength : undefined}
								maxlength={field.maxLength && field.maxLength < 1000000 ? field.maxLength : undefined}
								value={String(values[field.id] ?? '')}
								placeholder={field.placeholder ?? ''}
								oninput={(e) => (values = { ...values, [field.id]: e.currentTarget.value })}
								class="w-full rounded-lg border border-zinc-700 bg-zinc-950 px-3 py-2 text-xs text-zinc-100 focus:outline-none focus:border-sky-500 {field.monospace
									? 'font-mono'
									: ''}"
							></textarea>
						{:else if field.type === 'file'}
							<label for="act-{field.id}" class="block text-xs font-medium text-zinc-300 mb-1">
								{field.label}
							</label>
							<input
								id="act-{field.id}"
								type="file"
								required={field.required}
								accept={(field.acceptExtensions ?? []).map((ext) => `.${ext.replace(/^\./, '')}`).join(',')}
								onchange={(e) => {
									const f = (e.currentTarget as HTMLInputElement).files?.[0] ?? null;
									files = { ...files, [field.id]: f };
								}}
								class="block w-full text-xs text-zinc-300 file:mr-2.5 file:rounded file:border-0 file:bg-zinc-800 file:px-3 file:py-1.5 file:text-xs file:text-zinc-200 hover:file:bg-zinc-700"
							/>
						{:else}
							<label for="act-{field.id}" class="block text-xs font-medium text-zinc-300 mb-1">
								{field.label}
							</label>
							<input
								id="act-{field.id}"
								type="text"
								required={field.required}
								minlength={field.minLength && field.minLength > 0 ? field.minLength : undefined}
								maxlength={field.maxLength && field.maxLength < 1000000 ? field.maxLength : undefined}
								value={String(values[field.id] ?? '')}
								placeholder={field.placeholder ?? ''}
								oninput={(e) => (values = { ...values, [field.id]: e.currentTarget.value })}
								class="w-full rounded-lg border border-zinc-700 bg-zinc-950 px-3 py-2 text-xs text-zinc-100 focus:outline-none focus:border-sky-500"
							/>
						{/if}
					</div>
				{/each}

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
						disabled={busy}
						class="rounded-lg px-4 py-1.5 text-xs font-medium text-white disabled:opacity-50 cursor-pointer {action.destructive
							? 'bg-rose-600 hover:bg-rose-500'
							: 'bg-sky-600 hover:bg-sky-500'}"
					>
						{busy ? 'Running...' : (action.submitLabel || 'Apply')}
					</button>
				</div>
			</form>
		</div>
	</div>
{/if}
