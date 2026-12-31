<script lang="ts">
	import { onMount } from 'svelte';

	let {
		label = 'Initializing'
	}: {
		label?: string;
	} = $props();

	const frames = ['0 o o', 'o 0 o', 'o o 0', 'o 0 o'];
	let frameIndex = $state(0);
	let visible = $state(false);

	onMount(() => {
		const delayTimer = setTimeout(() => {
			visible = true;
		}, 800);
		const timer = setInterval(() => {
			frameIndex = (frameIndex + 1) % frames.length;
		}, 200);
		return () => {
			clearTimeout(delayTimer);
			clearInterval(timer);
		};
	});
</script>

{#if visible}
	<div class="flex flex-col items-center justify-center gap-2 select-none">
		<span class="font-mono text-sm tracking-widest text-sky-400">{frames[frameIndex]}</span>
		<span class="text-xs text-zinc-400">{label}</span>
	</div>
{/if}
