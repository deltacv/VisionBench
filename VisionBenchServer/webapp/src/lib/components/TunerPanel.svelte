<script lang="ts">
	import type { TunableFieldInfo } from '../types';

	let {
		tunables,
		onUpdateTunable
	}: {
		tunables: TunableFieldInfo[];
		onUpdateTunable: (name: string, index: number, value: string) => void;
	} = $props();

	let sliderBounds = $state<Record<string, { min: number; max: number }>>({});
	let expandedRanges = $state<Record<string, boolean>>({});

	function isNumericType(field: TunableFieldInfo): boolean {
		return (
			field.allowMode === 'ONLY_NUMBERS' ||
			field.allowMode === 'ONLY_NUMBERS_DECIMAL' ||
			['int', 'Integer', 'double', 'Double', 'float', 'Float', 'long', 'Long', 'Scalar'].includes(
				field.type
			)
		);
	}

	function isDecimalType(field: TunableFieldInfo): boolean {
		return (
			field.allowMode === 'ONLY_NUMBERS_DECIMAL' ||
			['double', 'Double', 'float', 'Float', 'Scalar'].includes(field.type)
		);
	}

	function getBounds(fieldName: string, currentVal: number) {
		const existing = sliderBounds[fieldName];
		if (existing) return existing;
		const max = currentVal > 255 ? Math.ceil(currentVal * 1.5) : 255;
		const min = currentVal < 0 ? Math.floor(currentVal * 1.5) : 0;
		return { min, max };
	}

	function setBounds(fieldName: string, min: number, max: number) {
		sliderBounds = { ...sliderBounds, [fieldName]: { min, max } };
	}
</script>

{#if tunables.length === 0}
	<div class="flex-1 flex items-center justify-center text-center py-12">
		<p class="text-xs text-zinc-500">No tunable fields on the active pipeline.</p>
	</div>
{:else}
	<div class="divide-y divide-zinc-800/70 -mx-1">
		{#each tunables as field}
			{@const isNumeric = isNumericType(field)}
			{@const firstNum = isNumeric ? Number(field.values[0]?.value) || 0 : 0}
			{@const fieldBounds = isNumeric ? getBounds(field.name, firstNum) : null}
			{@const showRange = expandedRanges[field.name] ?? false}
			<div class="py-3 px-1 first:pt-0 last:pb-0 flex flex-col gap-2">
				<div class="flex items-baseline justify-between gap-2">
					<div class="flex items-baseline gap-2 min-w-0">
						<span class="text-xs font-medium text-zinc-100 truncate">{field.name}</span>
						<span class="text-[11px] font-mono text-zinc-500 shrink-0">{field.type}</span>
					</div>
					{#if isNumeric && fieldBounds}
						<button
							type="button"
							onclick={() =>
								(expandedRanges = {
									...expandedRanges,
									[field.name]: !showRange
								})}
							title="Adjust slider range"
							class="text-[10px] font-mono transition cursor-pointer shrink-0 {showRange
								? 'text-sky-400'
								: 'text-zinc-500 hover:text-zinc-300'}"
						>
							{fieldBounds.min}..{fieldBounds.max}
						</button>
					{/if}
				</div>

				<div class="flex flex-col gap-2">
					{#each field.values as tv}
						{#if field.type === 'boolean' || field.type === 'Boolean'}
							{@const checked = tv.value === 'true'}
							<div class="flex items-center justify-between gap-2">
								{#if field.values.length > 1}
									<span class="text-[11px] font-mono text-zinc-500">[{tv.index}]</span>
								{:else}
									<span class="text-[11px] font-mono text-zinc-400">{checked ? 'true' : 'false'}</span>
								{/if}
								<button
									type="button"
									role="switch"
									aria-checked={checked}
									aria-label={`Toggle ${field.name}`}
									onclick={() => onUpdateTunable(field.name, tv.index, String(!checked))}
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
						{:else if isNumeric}
							{@const numVal = Number(tv.value) || 0}
							{@const bounds = getBounds(field.name, numVal)}
							{@const step = isDecimalType(field) ? 0.1 : 1}
							<div class="flex items-center gap-2.5">
								{#if field.values.length > 1}
									<span class="text-[11px] font-mono text-zinc-500 w-6 shrink-0">[{tv.index}]</span>
								{/if}
								<input
									type="range"
									min={bounds.min}
									max={bounds.max}
									{step}
									value={numVal}
									oninput={(e) => onUpdateTunable(field.name, tv.index, e.currentTarget.value)}
									class="tuner-slider flex-1"
								/>
								<input
									type="number"
									{step}
									value={tv.value}
									onchange={(e) => onUpdateTunable(field.name, tv.index, e.currentTarget.value)}
									class="tuner-number w-18 rounded-md border border-zinc-700/80 bg-zinc-950 px-2 py-1 text-xs font-mono text-zinc-100 text-right focus:border-sky-500 focus:outline-none"
								/>
							</div>
						{:else}
							<div class="flex items-center gap-2">
								{#if field.values.length > 1}
									<span class="text-[11px] font-mono text-zinc-500 w-6 shrink-0">[{tv.index}]</span>
								{/if}
								<input
									type="text"
									value={tv.value}
									onchange={(e) => onUpdateTunable(field.name, tv.index, e.currentTarget.value)}
									class="flex-1 rounded-md border border-zinc-700/80 bg-zinc-950 px-2.5 py-1 text-xs font-mono text-zinc-100 focus:border-sky-500 focus:outline-none"
								/>
							</div>
						{/if}
					{/each}

					{#if isNumeric && fieldBounds && showRange}
						<div class="flex items-center justify-end gap-1.5 pt-0.5 text-[11px] text-zinc-500 font-mono">
							<span>Range</span>
							<input
								type="number"
								value={fieldBounds.min}
								onchange={(e) =>
									setBounds(field.name, Number(e.currentTarget.value), fieldBounds.max)}
								class="tuner-number w-16 rounded border border-zinc-700/80 bg-zinc-950 px-1.5 py-0.5 text-center text-zinc-200 focus:border-sky-500 focus:outline-none"
							/>
							<span>to</span>
							<input
								type="number"
								value={fieldBounds.max}
								onchange={(e) =>
									setBounds(field.name, fieldBounds.min, Number(e.currentTarget.value))}
								class="tuner-number w-16 rounded border border-zinc-700/80 bg-zinc-950 px-1.5 py-0.5 text-center text-zinc-200 focus:border-sky-500 focus:outline-none"
							/>
						</div>
					{/if}
				</div>
			</div>
		{/each}
	</div>
{/if}

<style>
	.tuner-number {
		appearance: textfield;
		-moz-appearance: textfield;
	}
	.tuner-number::-webkit-outer-spin-button,
	.tuner-number::-webkit-inner-spin-button {
		-webkit-appearance: none;
		margin: 0;
	}

	.tuner-slider {
		-webkit-appearance: none;
		appearance: none;
		height: 6px;
		border-radius: 9999px;
		background: rgb(39 39 42);
		cursor: pointer;
		outline: none;
	}
	.tuner-slider::-webkit-slider-thumb {
		-webkit-appearance: none;
		appearance: none;
		width: 14px;
		height: 14px;
		border-radius: 9999px;
		background: rgb(56 189 248);
		border: 2px solid rgb(24 24 27);
		box-shadow: 0 0 0 1px rgb(14 165 233 / 0.5);
		transition: transform 0.12s ease, background-color 0.12s ease;
	}
	.tuner-slider::-webkit-slider-thumb:hover {
		transform: scale(1.12);
		background: rgb(125 211 252);
	}
	.tuner-slider::-moz-range-thumb {
		width: 14px;
		height: 14px;
		border-radius: 9999px;
		background: rgb(56 189 248);
		border: 2px solid rgb(24 24 27);
		box-shadow: 0 0 0 1px rgb(14 165 233 / 0.5);
		transition: transform 0.12s ease, background-color 0.12s ease;
	}
	.tuner-slider::-moz-range-thumb:hover {
		transform: scale(1.12);
		background: rgb(125 211 252);
	}
</style>
