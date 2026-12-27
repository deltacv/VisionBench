export type ToastTone = 'info' | 'success' | 'error';

export interface ToastItem {
	id: number;
	key?: string;
	message: string;
	tone: ToastTone;
	spinning?: boolean;
}

let nextId = 1;
let toasts = $state<ToastItem[]>([]);
const timers = new Map<number, ReturnType<typeof setTimeout>>();

export function getToasts(): ToastItem[] {
	return toasts;
}

export function dismissToast(id: number) {
	const t = timers.get(id);
	if (t) {
		clearTimeout(t);
		timers.delete(id);
	}
	toasts = toasts.filter((item) => item.id !== id);
}

export function showToast(
	message: string,
	tone: ToastTone = 'info',
	options?: { key?: string; durationMs?: number; spinning?: boolean }
): number {
	const key = options?.key;
	const durationMs = options?.durationMs ?? (tone === 'error' ? 5500 : 3500);
	const spinning = options?.spinning ?? false;

	if (key) {
		const existing = toasts.find((item) => item.key === key);
		if (existing) {
			const prevTimer = timers.get(existing.id);
			if (prevTimer) {
				clearTimeout(prevTimer);
				timers.delete(existing.id);
			}
			toasts = toasts.map((item) =>
				item.id === existing.id ? { ...item, message, tone, spinning } : item
			);
			if (durationMs > 0) {
				timers.set(
					existing.id,
					setTimeout(() => dismissToast(existing.id), durationMs)
				);
			}
			return existing.id;
		}
	}

	const id = nextId++;
	toasts = [...toasts.slice(-4), { id, key, message, tone, spinning }];
	if (durationMs > 0) {
		timers.set(
			id,
			setTimeout(() => dismissToast(id), durationMs)
		);
	}
	return id;
}
