const MAX_CONTEXT_LEN = 22;

export interface DisambiguablePipeline {
	index: number;
	name: string;
	fullName: string;
}

/**
 * Computes a compact disambiguating path prefix (ending with `/`) for each pipeline
 * whose `name` collides with at least one other pipeline in the list.
 * Unique names map to `""`.
 */
export function computePipelinePrefixes(
	pipelines: readonly DisambiguablePipeline[]
): Map<number, string> {
	const result = new Map<number, string>();
	const byName = new Map<string, DisambiguablePipeline[]>();

	for (const p of pipelines) {
		let group = byName.get(p.name);
		if (!group) {
			group = [];
			byName.set(p.name, group);
		}
		group.push(p);
	}

	for (const group of byName.values()) {
		if (group.length <= 1) {
			for (const p of group) result.set(p.index, '');
			continue;
		}

		const segmentsByIndex = new Map<number, string[]>();
		for (const p of group) {
			segmentsByIndex.set(p.index, extractPackageSegments(p.fullName, p.name));
		}

		for (const p of group) {
			const segs = segmentsByIndex.get(p.index) ?? [];
			if (segs.length === 0) {
				const anyNonEmpty = group.some(
					(other) => other.index !== p.index && (segmentsByIndex.get(other.index)?.length ?? 0) > 0
				);
				result.set(p.index, anyNonEmpty ? '(default)/' : '');
				continue;
			}

			let chosenK = segs.length;
			for (let k = 1; k <= segs.length; k++) {
				const mySuffix = segs.slice(-k);
				const collides = group.some((other) => {
					if (other.index === p.index) return false;
					const otherSegs = segmentsByIndex.get(other.index) ?? [];
					if (otherSegs.length < k) return false;
					const otherSuffix = otherSegs.slice(-k);
					return mySuffix.every((seg, idx) => seg === otherSuffix[idx]);
				});
				if (!collides) {
					chosenK = k;
					break;
				}
			}

			const suffix = segs.slice(-chosenK);
			const hasMorePrefix = chosenK < segs.length;
			result.set(p.index, formatCompactPrefix(suffix, hasMorePrefix));
		}
	}

	return result;
}

function extractPackageSegments(fullName: string, simpleName: string): string[] {
	const parts = fullName.split(/[./]/).filter(Boolean);
	if (parts.length > 0 && parts[parts.length - 1] === simpleName) {
		return parts.slice(0, -1);
	}
	return parts.length > 1 ? parts.slice(0, -1) : [];
}

function formatCompactPrefix(suffix: string[], hasMorePrefix: boolean): string {
	const lead = hasMorePrefix ? '../' : '';
	const full = `${lead}${suffix.join('/')}/`;
	if (full.length <= MAX_CONTEXT_LEN) return full;

	const headRaw = suffix[0];
	const head = headRaw.length > 10 ? `${headRaw.slice(0, 9)}..` : headRaw;
	const tail = suffix.slice(1).map((seg) => (seg.length > 3 ? `${seg.slice(0, 1)}..` : seg));

	const compacted = tail.length > 2 ? [head, '..', tail[tail.length - 1]] : [head, ...tail];
	return `${lead}${compacted.join('/')}/`;
}
