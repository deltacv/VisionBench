<script lang="ts">
	import { onMount } from 'svelte';
	import {
		DEFAULT_WORKSPACE_CONFIG_SCHEMA,
		type ConfigFieldSchema,
		type ConfigPathPickerMode,
		type ConfigSchema
	} from '../workspaceConfigSchema';
	import FolderPickerModal from './FolderPickerModal.svelte';

	let {
		content,
		schema: propSchema,
		onChange
	}: {
		content: string;
		schema?: ConfigSchema;
		onChange: (nextJson: string) => void;
	} = $props();

	let fetchedSchema = $state<ConfigSchema | null>(null);
	const activeSchema = $derived(propSchema ?? fetchedSchema ?? DEFAULT_WORKSPACE_CONFIG_SCHEMA);

	let arrayDrafts = $state<Record<string, string>>({});
	let pickerTarget = $state<{
		scope: 'root' | 'plugin-path' | 'plugin-setting';
		pluginId?: string;
		field: ConfigFieldSchema;
	} | null>(null);

	onMount(async () => {
		if (propSchema) return;
		try {
			const res = await fetch('/api/workspace/schema');
			if (res.ok) {
				fetchedSchema = await res.json();
			}
		} catch {
			// Fallback to DEFAULT_WORKSPACE_CONFIG_SCHEMA
		}
	});

	const parsedState = $derived.by(() => {
		try {
			const obj = JSON.parse(content || '{}');
			if (obj && typeof obj === 'object' && !Array.isArray(obj)) {
				return { ok: true as const, data: obj as Record<string, unknown> };
			}
			return { ok: false as const, error: 'Root JSON value must be an object.' };
		} catch (err) {
			return {
				ok: false as const,
				error: err instanceof Error ? err.message : 'Invalid JSON syntax'
			};
		}
	});

	const pluginEntries = $derived.by(() => {
		if (!parsedState.ok) return [] as { id: string; data: Record<string, unknown> }[];
		const rawPlugins =
			parsedState.data.plugins &&
			typeof parsedState.data.plugins === 'object' &&
			!Array.isArray(parsedState.data.plugins)
				? (parsedState.data.plugins as Record<string, unknown>)
				: {};

		const ids = new Set<string>([
			...Object.keys(rawPlugins),
			...Object.keys(activeSchema.pluginSchemas ?? {})
		]);

		return Array.from(ids).map((id) => {
			const entry = rawPlugins[id];
			const data =
				entry && typeof entry === 'object' && !Array.isArray(entry)
					? (entry as Record<string, unknown>)
					: { enabled: true, paths: {}, settings: {} };
			return { id, data };
		});
	});

	function inferFieldSchema(key: string, value: unknown, defaultPicker?: ConfigPathPickerMode): ConfigFieldSchema {
		if (typeof value === 'boolean') {
			return { key, label: key, description: '', type: 'boolean', defaultValue: value };
		}
		if (typeof value === 'number') {
			return { key, label: key, description: '', type: 'number', defaultValue: value };
		}
		if (Array.isArray(value) && value.every((v) => typeof v === 'string')) {
			return { key, label: key, description: '', type: 'string[]', defaultValue: value };
		}
		return {
			key,
			label: key,
			description: '',
			type: 'string',
			defaultValue: typeof value === 'string' ? value : '',
			pathPicker: defaultPicker ?? null
		};
	}

	function resolvePluginFields(pluginId: string, pluginData: Record<string, unknown>) {
		const meta = activeSchema.pluginSchemas?.[pluginId];
		const rawPaths =
			pluginData.paths && typeof pluginData.paths === 'object' && !Array.isArray(pluginData.paths)
				? (pluginData.paths as Record<string, unknown>)
				: {};
		const rawSettings =
			pluginData.settings &&
			typeof pluginData.settings === 'object' &&
			!Array.isArray(pluginData.settings)
				? (pluginData.settings as Record<string, unknown>)
				: {};

		const pathFields: ConfigFieldSchema[] = [...(meta?.pathFields ?? [])];
		const knownPathKeys = new Set(pathFields.map((f) => f.key));
		for (const [k, v] of Object.entries(rawPaths)) {
			if (!knownPathKeys.has(k)) {
				pathFields.push(inferFieldSchema(k, v, 'dir'));
			}
		}

		const settingFields: ConfigFieldSchema[] = [...(meta?.settingFields ?? [])];
		const knownSettingKeys = new Set(settingFields.map((f) => f.key));
		const complexSettingKeys: string[] = [];
		for (const [k, v] of Object.entries(rawSettings)) {
			if (knownSettingKeys.has(k)) continue;
			if (
				typeof v === 'boolean' ||
				typeof v === 'number' ||
				typeof v === 'string' ||
				(Array.isArray(v) && v.every((x) => typeof x === 'string'))
			) {
				settingFields.push(inferFieldSchema(k, v));
			} else {
				complexSettingKeys.push(k);
			}
		}

		return {
			title: meta?.title || pluginId,
			description: meta?.description || '',
			enabled: typeof pluginData.enabled === 'boolean' ? pluginData.enabled : true,
			rawPaths,
			rawSettings,
			pathFields,
			settingFields,
			complexSettingKeys
		};
	}

	function getFieldBoolean(source: Record<string, unknown>, field: ConfigFieldSchema): boolean {
		const raw = source[field.key];
		return typeof raw === 'boolean' ? raw : Boolean(field.defaultValue);
	}

	function getFieldString(source: Record<string, unknown>, field: ConfigFieldSchema): string {
		const raw = source[field.key];
		return typeof raw === 'string' ? raw : String(field.defaultValue ?? '');
	}

	function getFieldNumber(source: Record<string, unknown>, field: ConfigFieldSchema): number {
		const raw = source[field.key];
		return typeof raw === 'number' ? raw : Number(field.defaultValue ?? 0) || 0;
	}

	function getFieldArray(source: Record<string, unknown>, field: ConfigFieldSchema): string[] {
		const raw = source[field.key];
		if (!Array.isArray(raw)) return [];
		return raw.filter((v): v is string => typeof v === 'string');
	}

	function commitJson(nextRoot: Record<string, unknown>) {
		onChange(JSON.stringify(nextRoot, null, 2) + '\n');
	}

	function updateRootField(key: string, value: unknown) {
		if (!parsedState.ok) return;
		commitJson({ ...parsedState.data, [key]: value });
	}

	function updatePluginEntry(
		pluginId: string,
		mutator: (entry: Record<string, unknown>) => Record<string, unknown>
	) {
		if (!parsedState.ok) return;
		const existingPlugins =
			parsedState.data.plugins &&
			typeof parsedState.data.plugins === 'object' &&
			!Array.isArray(parsedState.data.plugins)
				? (parsedState.data.plugins as Record<string, unknown>)
				: {};
		const currentEntry =
			existingPlugins[pluginId] &&
			typeof existingPlugins[pluginId] === 'object' &&
			!Array.isArray(existingPlugins[pluginId])
				? (existingPlugins[pluginId] as Record<string, unknown>)
				: { enabled: true, paths: {}, settings: {} };

		commitJson({
			...parsedState.data,
			plugins: {
				...existingPlugins,
				[pluginId]: mutator({ ...currentEntry })
			}
		});
	}

	function updatePluginPath(pluginId: string, key: string, value: string) {
		updatePluginEntry(pluginId, (entry) => {
			const paths =
				entry.paths && typeof entry.paths === 'object' && !Array.isArray(entry.paths)
					? (entry.paths as Record<string, unknown>)
					: {};
			return { ...entry, paths: { ...paths, [key]: value } };
		});
	}

	function updatePluginSetting(pluginId: string, key: string, value: unknown) {
		updatePluginEntry(pluginId, (entry) => {
			const settings =
				entry.settings && typeof entry.settings === 'object' && !Array.isArray(entry.settings)
					? (entry.settings as Record<string, unknown>)
					: {};
			return { ...entry, settings: { ...settings, [key]: value } };
		});
	}

	function addArrayItem(
		ev: SubmitEvent,
		draftKey: string,
		current: string[],
		field: ConfigFieldSchema,
		onUpdate: (next: string[]) => void
	) {
		ev.preventDefault();
		let trimmed = (arrayDrafts[draftKey] ?? '').trim();
		if (field.stripLeadingDot) {
			trimmed = trimmed.replace(/^\./, '');
		}
		if (!trimmed) return;
		if (!current.includes(trimmed)) {
			onUpdate([...current, trimmed]);
		}
		arrayDrafts = { ...arrayDrafts, [draftKey]: '' };
	}

	function handlePickerSelect(pickedPath: string) {
		if (!pickerTarget || !parsedState.ok) return;
		const { scope, pluginId, field } = pickerTarget;
		if (scope === 'root') {
			if (field.type === 'string') {
				updateRootField(field.key, pickedPath);
			} else if (field.type === 'string[]') {
				const current = getFieldArray(parsedState.data, field);
				if (!current.includes(pickedPath)) {
					updateRootField(field.key, [...current, pickedPath]);
				}
			}
		} else if (scope === 'plugin-path' && pluginId) {
			updatePluginPath(pluginId, field.key, pickedPath);
		} else if (scope === 'plugin-setting' && pluginId) {
			if (field.type === 'string') {
				updatePluginSetting(pluginId, field.key, pickedPath);
			} else if (field.type === 'string[]') {
				const pluginObj = pluginEntries.find((p) => p.id === pluginId)?.data ?? {};
				const rawSettings =
					pluginObj.settings && typeof pluginObj.settings === 'object' && !Array.isArray(pluginObj.settings)
						? (pluginObj.settings as Record<string, unknown>)
						: {};
				const current = getFieldArray(rawSettings, field);
				if (!current.includes(pickedPath)) {
					updatePluginSetting(pluginId, field.key, [...current, pickedPath]);
				}
			}
		}
	}
</script>

{#snippet renderField(
	field: ConfigFieldSchema,
	source: Record<string, unknown>,
	scope: 'root' | 'plugin-path' | 'plugin-setting',
	pluginId: string | undefined,
	onSetValue: (val: unknown) => void
)}
	{@const draftKey = `${scope}:${pluginId ?? 'root'}:${field.key}`}
	{#if field.type === 'boolean'}
		{@const checked = getFieldBoolean(source, field)}
		<div class="py-3.5">
			<div class="max-w-md flex items-center justify-between gap-4">
				<div class="min-w-0">
					<div class="text-xs font-medium text-zinc-100">{field.label}</div>
					{#if field.description}
						<p class="text-[11px] text-zinc-400 mt-0.5">{field.description}</p>
					{/if}
				</div>
				<button
					type="button"
					role="switch"
					aria-checked={checked}
					aria-label={`Toggle ${field.label}`}
					onclick={() => onSetValue(!checked)}
					class="relative inline-flex h-5 w-9 shrink-0 items-center rounded-full border transition cursor-pointer {checked
						? 'border-sky-500/70 bg-sky-600'
						: 'border-zinc-700 bg-zinc-800'}"
				>
					<span
						class="inline-block h-3.5 w-3.5 rounded-full bg-white transition-transform {checked
							? 'translate-x-4'
							: 'translate-x-0.5'}"
					></span>
				</button>
			</div>
		</div>
	{:else if field.type === 'number'}
		<div class="py-3.5 flex flex-col gap-1.5">
			<label for={`cfg-${draftKey}`} class="text-xs font-medium text-zinc-100">
				{field.label}
			</label>
			{#if field.description}
				<p class="text-[11px] text-zinc-400">{field.description}</p>
			{/if}
			<input
				id={`cfg-${draftKey}`}
				type="number"
				value={getFieldNumber(source, field)}
				oninput={(e) => {
					const raw = e.currentTarget.value.trim();
					if (raw === '') return;
					const n = Number(raw);
					if (Number.isFinite(n)) onSetValue(n);
				}}
				class="mt-1 max-w-md rounded-md border border-zinc-700/80 bg-zinc-950 px-2.5 py-1.5 text-xs font-mono text-zinc-100 focus:border-sky-500 focus:outline-none"
			/>
		</div>
	{:else if field.type === 'string'}
		<div class="py-3.5 flex flex-col gap-1.5">
			<label for={`cfg-${draftKey}`} class="text-xs font-medium text-zinc-100">
				{field.label}
			</label>
			{#if field.description}
				<p class="text-[11px] text-zinc-400">{field.description}</p>
			{/if}
			<div class="mt-1 flex items-center gap-2 max-w-md">
				<input
					id={`cfg-${draftKey}`}
					type="text"
					value={getFieldString(source, field)}
					placeholder={field.placeholder ?? ''}
					oninput={(e) => onSetValue(e.currentTarget.value)}
					class="flex-1 rounded-md border border-zinc-700/80 bg-zinc-950 px-2.5 py-1.5 text-xs font-mono text-zinc-100 focus:border-sky-500 focus:outline-none"
				/>
				{#if field.pathPicker}
					<button
						type="button"
						onclick={() => (pickerTarget = { scope, pluginId, field })}
						class="shrink-0 rounded-md border border-zinc-700 bg-zinc-800 px-2.5 py-1.5 text-xs text-zinc-200 hover:bg-zinc-700 cursor-pointer"
					>
						Browse...
					</button>
				{/if}
			</div>
		</div>
	{:else if field.type === 'string[]'}
		{@const items = getFieldArray(source, field)}
		<div class="py-3.5 flex flex-col gap-2">
			<div>
				<div class="text-xs font-medium text-zinc-100">{field.label}</div>
				{#if field.description}
					<p class="text-[11px] text-zinc-400 mt-0.5">{field.description}</p>
				{/if}
			</div>
			{#if items.length > 0}
				<div class="flex flex-wrap gap-1.5">
					{#each items as item (item)}
						<span class="inline-flex items-center gap-1.5 rounded border border-zinc-700/80 bg-zinc-900 px-2 py-0.5 text-[11px] font-mono text-zinc-200">
							<span>{item}</span>
							<button
								type="button"
								onclick={() => onSetValue(items.filter((v) => v !== item))}
								title="Remove"
								class="text-zinc-500 hover:text-rose-400 cursor-pointer"
							>
								✕
							</button>
						</span>
					{/each}
				</div>
			{/if}
			<form
				onsubmit={(e) => addArrayItem(e, draftKey, items, field, onSetValue)}
				class="flex items-center gap-2 max-w-md"
			>
				<input
					type="text"
					value={arrayDrafts[draftKey] ?? ''}
					oninput={(e) =>
						(arrayDrafts = { ...arrayDrafts, [draftKey]: e.currentTarget.value })}
					placeholder={field.placeholder ?? 'Add value...'}
					class="flex-1 rounded-md border border-zinc-700/80 bg-zinc-950 px-2.5 py-1 text-xs font-mono text-zinc-100 placeholder:text-zinc-600 focus:border-sky-500 focus:outline-none"
				/>
				<button
					type="submit"
					class="rounded-md border border-zinc-700 bg-zinc-800 px-2.5 py-1 text-xs text-zinc-200 hover:bg-zinc-700 cursor-pointer"
				>
					Add
				</button>
				{#if field.pathPicker}
					<button
						type="button"
						onclick={() => (pickerTarget = { scope, pluginId, field })}
						class="shrink-0 rounded-md border border-zinc-700 bg-zinc-800 px-2.5 py-1 text-xs text-zinc-200 hover:bg-zinc-700 cursor-pointer"
					>
						Browse...
					</button>
				{/if}
			</form>
		</div>
	{/if}
{/snippet}

<div class="w-full h-full overflow-y-auto bg-[#1e1e1e] text-zinc-200 p-6">
	<div class="max-w-2xl mx-auto">
		<div class="pb-4 border-b border-zinc-800">
			<h2 class="text-sm font-semibold text-zinc-100">{activeSchema.title}</h2>
			{#if activeSchema.subtitle}
				<p class="text-xs text-zinc-400 mt-1">{activeSchema.subtitle}</p>
			{/if}
		</div>

		{#if !parsedState.ok}
			<div class="mt-4 rounded-lg border border-rose-800/70 bg-rose-950/50 px-3.5 py-2.5 text-xs text-rose-200">
				Invalid JSON syntax: {parsedState.error}. Switch to <span class="font-semibold">Text View</span> to fix it.
			</div>
		{:else}
			<div class="divide-y divide-zinc-800/70">
				{#each activeSchema.fields as field (field.key)}
					{@render renderField(field, parsedState.data, 'root', undefined, (val) =>
						updateRootField(field.key, val)
					)}
				{/each}
			</div>

			{#if pluginEntries.length > 0}
				<div class="mt-6 pt-5 border-t border-zinc-800 space-y-6">
					<div class="text-xs font-semibold uppercase tracking-wider text-zinc-400">
						Plugin Settings
					</div>
					{#each pluginEntries as plugin (plugin.id)}
						{@const resolved = resolvePluginFields(plugin.id, plugin.data)}
						<div class="border-l-2 border-zinc-800 pl-4">
							<div class="max-w-md flex items-center justify-between gap-4 pb-2">
								<div class="min-w-0">
									<div class="text-xs font-semibold text-zinc-100 font-mono truncate">
										{resolved.title}
									</div>
									{#if resolved.description}
										<p class="text-[11px] text-zinc-400 mt-0.5">{resolved.description}</p>
									{/if}
								</div>
								<button
									type="button"
									role="switch"
									aria-checked={resolved.enabled}
									aria-label={`Toggle ${resolved.title}`}
									onclick={() =>
										updatePluginEntry(plugin.id, (entry) => ({
											...entry,
											enabled: !resolved.enabled
										}))}
									class="relative inline-flex h-5 w-9 shrink-0 items-center rounded-full border transition cursor-pointer {resolved.enabled
										? 'border-sky-500/70 bg-sky-600'
										: 'border-zinc-700 bg-zinc-800'}"
								>
									<span
										class="inline-block h-3.5 w-3.5 rounded-full bg-white transition-transform {resolved.enabled
											? 'translate-x-4'
											: 'translate-x-0.5'}"
									></span>
								</button>
							</div>

							<div class="divide-y divide-zinc-800/60">
								{#each resolved.pathFields as pField (pField.key)}
									{@render renderField(
										pField,
										resolved.rawPaths,
										'plugin-path',
										plugin.id,
										(val) => updatePluginPath(plugin.id, pField.key, String(val))
									)}
								{/each}

								{#each resolved.settingFields as sField (sField.key)}
									{@render renderField(
										sField,
										resolved.rawSettings,
										'plugin-setting',
										plugin.id,
										(val) => updatePluginSetting(plugin.id, sField.key, val)
									)}
								{/each}

								{#if resolved.complexSettingKeys.length > 0}
									<div class="py-3 text-[11px] text-zinc-400">
										Nested settings (<span class="font-mono text-zinc-300">{resolved.complexSettingKeys.join(', ')}</span>) can be edited in <span class="font-semibold">Text View</span>.
									</div>
								{/if}
							</div>
						</div>
					{/each}
				</div>
			{/if}
		{/if}
	</div>
</div>

<FolderPickerModal
	open={pickerTarget !== null}
	mode={pickerTarget?.field.pathPicker ?? 'dir'}
	initialPath="."
	title={pickerTarget ? `Select ${pickerTarget.field.label}` : 'Select Path'}
	onClose={() => (pickerTarget = null)}
	onSelect={handlePickerSelect}
/>
