<script lang="ts">
	import { onDestroy } from 'svelte';
	import InitializingIndicator from './InitializingIndicator.svelte';

	let {
		basePath,
		onSessionLost
	}: {
		basePath: string;
		onSessionLost?: () => void;
	} = $props();

	let containerEl: HTMLDivElement | undefined = $state();
	let canvas: HTMLCanvasElement | undefined = $state();
	let filePicker: HTMLInputElement | undefined = $state();
	let statusText = $state<string | null>('Connecting...');
	let hasFirstFrame = $state(false);

	interface WebGlRendererInstance {
		renderDrawData(buf: ArrayBuffer): number | bigint;
		handleTextureRaw(buf: ArrayBuffer): void;
		handleTextureJpeg(buf: ArrayBuffer): void;
		handleTextureDelete(buf: ArrayBuffer): void;
	}

	type WebGlRendererConstructor = new (canvas: HTMLCanvasElement) => WebGlRendererInstance;

	const CONFIG_COOKIE_NAME = 'visiongraph_config';

	function normalizeBasePath(raw: string): string {
		let bp = raw.trim();
		if (bp.endsWith('/index.html')) {
			bp = bp.slice(0, -'index.html'.length);
		}
		if (!bp.endsWith('/')) bp += '/';
		return bp;
	}

	function ensureWebGlScript(bp: string): Promise<void> {
		const win = window as unknown as { WebGlImGuiRenderer?: WebGlRendererConstructor };
		if (win.WebGlImGuiRenderer) return Promise.resolve();
		const src = `${bp}webgl_renderer.js`;
		const existing = document.querySelector(`script[data-hosted-webgl="${src}"]`) as HTMLScriptElement | null;
		if (existing) {
			return new Promise((resolve, reject) => {
				if (win.WebGlImGuiRenderer) return resolve();
				existing.addEventListener('load', () => resolve(), { once: true });
				existing.addEventListener('error', () => reject(new Error('Failed to load webgl_renderer.js')), {
					once: true
				});
			});
		}
		return new Promise((resolve, reject) => {
			const script = document.createElement('script');
			script.src = src;
			script.dataset.hostedWebgl = src;
			script.onload = () => resolve();
			script.onerror = () => {
				script.remove();
				reject(new Error('Failed to load webgl_renderer.js'));
			};
			document.head.appendChild(script);
		});
	}

	function getCookie(name: string): string | null {
		const prefix = `${name}=`;
		const parts = document.cookie ? document.cookie.split('; ') : [];
		for (const part of parts) {
			if (part.startsWith(prefix)) {
				return decodeURIComponent(part.substring(prefix.length));
			}
		}
		return null;
	}

	function setCookie(name: string, value: string, maxAgeSeconds = 31536000) {
		document.cookie = `${name}=${encodeURIComponent(value)}; path=/; max-age=${maxAgeSeconds}; SameSite=Lax`;
	}

	function probeWebGl2Support(): boolean {
		try {
			const win = window as unknown as { WebGlImGuiRenderer?: WebGlRendererConstructor };
			if (!win.WebGlImGuiRenderer) return false;
			const testCanvas = document.createElement('canvas');
			return !!testCanvas.getContext('webgl2');
		} catch {
			return false;
		}
	}

	let cleanupActive: (() => void) | null = null;

	$effect(() => {
		const bp = normalizeBasePath(basePath);
		const targetContainer = containerEl;
		const targetCanvas = canvas;
		const targetPicker = filePicker;
		if (!bp || !targetContainer || !targetCanvas || !targetPicker) return;

		cleanupActive?.();
		hasFirstFrame = false;
		cleanupActive = mountSession(bp, targetContainer, targetCanvas, targetPicker);

		return () => {
			cleanupActive?.();
			cleanupActive = null;
		};
	});

	onDestroy(() => {
		cleanupActive?.();
		cleanupActive = null;
	});

	function mountSession(
		bp: string,
		targetContainer: HTMLDivElement,
		targetCanvas: HTMLCanvasElement,
		targetPicker: HTMLInputElement
	): () => void {
		let disposed = false;
		let ws: WebSocket | null = null;
		let reconnectTimer: ReturnType<typeof setTimeout> | null = null;
		let resizeTimer: ReturnType<typeof setTimeout> | null = null;
		let pointerMoveRaf = 0;
		let pendingPointerMove: { x: number; y: number } | null = null;
		let lastSentSizeKey = '';
		let lastMismatchSyncAt = 0;
		let failedAttempts = 0;

		let webglRenderer: WebGlRendererInstance | null = null;
		let ctx: CanvasRenderingContext2D | null = null;
		let isDrawing = false;
		let pendingFrame: { jpegView: Uint8Array; frameId: bigint; width: number; height: number } | null =
			null;
		let isComposing = false;
		const hasImageDecoder = typeof ImageDecoder !== 'undefined';

		function sendJson(obj: Record<string, unknown>) {
			if (!disposed && ws && ws.readyState === WebSocket.OPEN) {
				ws.send(JSON.stringify(obj));
			}
		}

		function getClampedDpr() {
			return Math.min(Math.max(window.devicePixelRatio || 1, 1), 2);
		}

		function computeAutoUiScale(cssWidth: number, cssHeight: number): number {
			const isCoarsePointer = window.matchMedia?.('(pointer: coarse)').matches ?? false;
			if (isCoarsePointer) return 1.0;
			if (cssWidth < 640 || cssHeight < 420) return 0.8;
			const screenMax = Math.max(window.screen?.width ?? cssWidth, window.screen?.height ?? cssHeight);
			if (screenMax >= 1920) return 0.82;
			if (screenMax >= 1280) return 0.85;
			return 0.9;
		}

		let currentUiScale = 1.0;

		function updateCanvasPresentationSize(cssWidth: number, cssHeight: number, dpr: number) {
			const clampedDpr = Math.min(Math.max(dpr || 1, 1), 2);
			const cssW = Math.max(1, Math.round(cssWidth));
			const cssH = Math.max(1, Math.round(cssHeight));
			const w = Math.max(1, Math.round(cssW * clampedDpr));
			const h = Math.max(1, Math.round(cssH * clampedDpr));
			const cssWStr = `${cssW}px`;
			const cssHStr = `${cssH}px`;
			if (targetCanvas.style.width !== cssWStr) targetCanvas.style.width = cssWStr;
			if (targetCanvas.style.height !== cssHStr) targetCanvas.style.height = cssHStr;
			if (targetCanvas.width !== w || targetCanvas.height !== h) {
				targetCanvas.width = w;
				targetCanvas.height = h;
			}
		}

		function sendResizeIfNeeded(force = false) {
			if (disposed || !ws || ws.readyState !== WebSocket.OPEN) return;
			const rect = targetContainer.getBoundingClientRect();
			const cssW = Math.round(rect.width);
			const cssH = Math.round(rect.height);
			if (cssW <= 0 || cssH <= 0) return;
			const uiScale = computeAutoUiScale(cssW, cssH);
			currentUiScale = uiScale;
			const logicalW = Math.max(1, Math.round(cssW / uiScale));
			const logicalH = Math.max(1, Math.round(cssH / uiScale));
			const dpr = getClampedDpr();
			const key = `${logicalW}x${logicalH}@${dpr}:${uiScale}`;
			if (!force && key === lastSentSizeKey) return;
			lastSentSizeKey = key;
			sendJson({
				type: 'resize',
				width: logicalW,
				height: logicalH,
				dpr
			});
		}

		async function decodeFrame(jpegView: Uint8Array) {
			if (hasImageDecoder) {
				let decoder: ImageDecoder | null = null;
				try {
					decoder = new ImageDecoder({ data: jpegView, type: 'image/jpeg' });
					const result = await decoder.decode();
					return result.image;
				} catch {
					// Fallback below
				} finally {
					if (decoder) {
						try {
							decoder.close();
						} catch {
							// Ignore
						}
					}
				}
			}
			const blob = new Blob([new Uint8Array(jpegView)], { type: 'image/jpeg' });
			return await createImageBitmap(blob);
		}

		async function pumpDrawLoop() {
			isDrawing = true;
			try {
				while (pendingFrame && !disposed) {
					const { jpegView, frameId, width: w, height: h } = pendingFrame;
					pendingFrame = null;

					sendJson({ type: 'frameAck', frameId: Number(frameId) });

					const frameImage = await decodeFrame(jpegView);
					if (disposed || !ctx) {
						frameImage.close();
						break;
					}
					const dpr = getClampedDpr();
					const cssW = Math.max(1, Math.round((w / dpr) * currentUiScale));
					const cssH = Math.max(1, Math.round((h / dpr) * currentUiScale));
					if (targetCanvas.style.width !== `${cssW}px`) targetCanvas.style.width = `${cssW}px`;
					if (targetCanvas.style.height !== `${cssH}px`) targetCanvas.style.height = `${cssH}px`;
					if (targetCanvas.width !== w || targetCanvas.height !== h) {
						targetCanvas.width = w;
						targetCanvas.height = h;
					}
					try {
						ctx.drawImage(frameImage, 0, 0, targetCanvas.width, targetCanvas.height);
						if (!hasFirstFrame) hasFirstFrame = true;
					} finally {
						frameImage.close();
					}
				}
			} catch (err) {
				console.error('Hosted canvas decode error:', err);
			} finally {
				isDrawing = false;
			}
		}

		function handleBinaryFrame(arrayBuffer: ArrayBuffer) {
			if (arrayBuffer.byteLength < 1) return;
			const type = new DataView(arrayBuffer, 0, 1).getUint8(0);

			if (type === 0x02 && webglRenderer) {
				if (arrayBuffer.byteLength >= 25) {
					const view = new DataView(arrayBuffer);
					const displaySizeX = Math.round(view.getFloat32(17, false));
					const displaySizeY = Math.round(view.getFloat32(21, false));
					if (displaySizeX > 0 && displaySizeY > 0) {
						const snappedCssW = Math.max(1, Math.round(displaySizeX * currentUiScale));
						const snappedCssH = Math.max(1, Math.round(displaySizeY * currentUiScale));
						updateCanvasPresentationSize(snappedCssW, snappedCssH, getClampedDpr());
						const rect = targetContainer.getBoundingClientRect();
						const targetCssW = Math.round(rect.width);
						const targetCssH = Math.round(rect.height);
						if (targetCssW > 0 && targetCssH > 0) {
							const expectedLogicalW = Math.max(1, Math.round(targetCssW / currentUiScale));
							const expectedLogicalH = Math.max(1, Math.round(targetCssH / currentUiScale));
							if (
								Math.abs(displaySizeX - expectedLogicalW) > 2 ||
								Math.abs(displaySizeY - expectedLogicalH) > 2
							) {
								const now = performance.now();
								if (now - lastMismatchSyncAt > 300) {
									lastMismatchSyncAt = now;
									sendResizeIfNeeded(true);
								}
							}
						}
					}
				}
				const frameId = webglRenderer.renderDrawData(arrayBuffer);
				sendJson({ type: 'frameAck', frameId: Number(frameId) });
				if (!hasFirstFrame) hasFirstFrame = true;
				return;
			}
			if (type === 0x03 && webglRenderer) {
				webglRenderer.handleTextureRaw(arrayBuffer);
				return;
			}
			if (type === 0x04 && webglRenderer) {
				webglRenderer.handleTextureJpeg(arrayBuffer);
				return;
			}
			if (type === 0x05 && webglRenderer) {
				webglRenderer.handleTextureDelete(arrayBuffer);
				return;
			}

			if (type !== 0x01 || !ctx || arrayBuffer.byteLength < 21) return;
			const view = new DataView(arrayBuffer, 0, 21);
			const frameId = view.getBigInt64(1, false);
			const width = view.getInt32(9, false);
			const height = view.getInt32(13, false);
			const payloadLength = view.getInt32(17, false);
			if (21 + payloadLength > arrayBuffer.byteLength) return;

			const jpegView = new Uint8Array(arrayBuffer, 21, payloadLength);
			pendingFrame = { jpegView, frameId, width, height };
			if (!isDrawing) {
				pumpDrawLoop();
			}
		}

		function triggerDownload(url: string, filename: string) {
			const a = document.createElement('a');
			a.href = url;
			a.download = filename || 'download';
			document.body.appendChild(a);
			a.click();
			a.remove();
		}

		function handleTextMessage(msg: Record<string, unknown>) {
			const win = window as unknown as { WebGlImGuiRenderer?: WebGlRendererConstructor };
			switch (msg.type) {
				case 'welcome':
					if (msg.activeRenderMode === 'webgl' && probeWebGl2Support() && win.WebGlImGuiRenderer) {
						if (!webglRenderer) {
							webglRenderer = new win.WebGlImGuiRenderer(targetCanvas);
						}
						ctx = null;
					} else {
						webglRenderer = null;
						if (!ctx) {
							ctx = targetCanvas.getContext('2d', { alpha: false });
						}
					}
					sendResizeIfNeeded(false);
					break;
				case 'cursor':
					targetCanvas.style.cursor = (msg.shape as string) || 'default';
					break;
				case 'clipboardSet':
					if (typeof msg.text === 'string' && navigator.clipboard?.writeText) {
						navigator.clipboard.writeText(msg.text).catch(() => {});
					}
					break;
				case 'saveConfig':
					if (typeof msg.configJson === 'string') {
						setCookie(CONFIG_COOKIE_NAME, msg.configJson);
					}
					break;
				case 'saveFile': {
					if (typeof msg.dataBase64 === 'string') {
						const raw = atob(msg.dataBase64);
						const bytes = new Uint8Array(raw.length);
						for (let i = 0; i < raw.length; i++) bytes[i] = raw.charCodeAt(i);
						const blob = new Blob([bytes], { type: 'application/octet-stream' });
						const url = URL.createObjectURL(blob);
						triggerDownload(url, String(msg.defaultName ?? 'download'));
						setTimeout(() => URL.revokeObjectURL(url), 5000);
					} else if (typeof msg.downloadUrl === 'string') {
						triggerDownload(msg.downloadUrl, String(msg.defaultName ?? 'download'));
					}
					sendJson({ type: 'saveFileResult', requestId: msg.requestId, status: 'OK' });
					break;
				}
				case 'openFileRequest': {
					const filters = Array.isArray(msg.filters)
						? (msg.filters as { extensions?: string[] }[])
						: [];
					const exts = filters
						.flatMap((f) => f.extensions || [])
						.map((ext) => (ext.startsWith('.') ? ext : `.${ext}`));
					targetPicker.accept = exts.join(',');
					targetPicker.value = '';
					let pickerHandled = false;
					const onWindowFocus = () => {
						setTimeout(() => {
							if (!pickerHandled && (!targetPicker.files || targetPicker.files.length === 0)) {
								pickerHandled = true;
								sendJson({ type: 'openFileResponse', requestId: msg.requestId, status: 'CANCELLED' });
							}
						}, 300);
					};
					window.addEventListener('focus', onWindowFocus, { once: true });
					targetPicker.onchange = async () => {
						if (pickerHandled) return;
						pickerHandled = true;
						window.removeEventListener('focus', onWindowFocus);
						const file = targetPicker.files?.[0];
						if (!file) {
							sendJson({ type: 'openFileResponse', requestId: msg.requestId, status: 'CANCELLED' });
							return;
						}
						const buf = await file.arrayBuffer();
						if (buf.byteLength <= 512 * 1024) {
							const bytes = new Uint8Array(buf);
							let binary = '';
							for (let i = 0; i < bytes.length; i++) binary += String.fromCharCode(bytes[i]);
							sendJson({
								type: 'openFileResponse',
								requestId: msg.requestId,
								status: 'OK',
								fileName: file.name,
								dataBase64: btoa(binary)
							});
						} else {
							const uploadRes = await fetch(`${bp}api/upload/${msg.requestId}`, {
								method: 'POST',
								headers: { 'X-File-Name': encodeURIComponent(file.name) },
								body: buf
							});
							if (!uploadRes.ok) {
								sendJson({ type: 'openFileResponse', requestId: msg.requestId, status: 'CANCELLED' });
							}
						}
					};
					targetPicker.click();
					break;
				}
				case 'error':
					console.error('Hosted editor server error:', msg.code, msg.message);
					break;
			}
		}

		async function connect() {
			if (disposed) return;
			statusText = failedAttempts > 0 ? 'Reconnecting...' : 'Connecting...';
			try {
				await ensureWebGlScript(bp);
				const cfgRes = await fetch(`${bp}config.json`);
				if (disposed) return;
				if (!cfgRes.ok) {
					failedAttempts++;
					if ((cfgRes.status === 404 || cfgRes.status === 410 || failedAttempts >= 2) && onSessionLost) {
						onSessionLost();
						return;
					}
					statusText = 'Reconnecting...';
					reconnectTimer = setTimeout(connect, 1200);
					return;
				}
				const cfg = await cfgRes.json();
				if (disposed) return;

				const wsProto = window.location.protocol === 'https:' ? 'wss:' : 'ws:';
				const wsPath = typeof cfg.wsPath === 'string' ? cfg.wsPath : './ws';
				const baseFull = new URL(bp, window.location.href);
				const resolved = new URL(wsPath, baseFull);
				resolved.protocol = wsProto;

				ws = new WebSocket(resolved.toString());
				ws.binaryType = 'arraybuffer';

				ws.onopen = () => {
					if (disposed) {
						ws?.close();
						return;
					}
					failedAttempts = 0;
					statusText = null;
					lastSentSizeKey = '';
					const rect = targetContainer.getBoundingClientRect();
					const w = rect.width > 0 ? Math.round(rect.width) : 800;
					const h = rect.height > 0 ? Math.round(rect.height) : 600;
					const uiScale = computeAutoUiScale(w, h);
					currentUiScale = uiScale;
					const logicalW = Math.max(1, Math.round(w / uiScale));
					const logicalH = Math.max(1, Math.round(h / uiScale));
					const dpr = getClampedDpr();
					updateCanvasPresentationSize(w, h, dpr);
					lastSentSizeKey = `${logicalW}x${logicalH}@${dpr}:${uiScale}`;
					sendJson({
						type: 'hello',
						protocolVersion: 1,
						width: logicalW,
						height: logicalH,
						dpr,
						preferredRenderMode: probeWebGl2Support() ? 'webgl' : 'jpeg',
						configJson: getCookie(CONFIG_COOKIE_NAME)
					});
					targetCanvas.focus();
				};

				ws.onclose = (event) => {
					if (disposed) return;
					if (event.code === 4000) {
						statusText = 'Session replaced by another view.';
						return;
					}
					if (event.code === 4001) {
						statusText = 'Unauthorized.';
						return;
					}
					failedAttempts++;
					if (failedAttempts >= 2 && onSessionLost) {
						onSessionLost();
						return;
					}
					statusText = 'Reconnecting...';
					reconnectTimer = setTimeout(connect, 1200);
				};

				ws.onerror = () => {
					ws?.close();
				};

				ws.onmessage = (event) => {
					if (disposed) return;
					if (event.data instanceof ArrayBuffer) {
						handleBinaryFrame(event.data);
					} else if (typeof event.data === 'string') {
						try {
							handleTextMessage(JSON.parse(event.data));
						} catch (err) {
							console.error('Hosted canvas invalid JSON message:', err);
						}
					}
				};
			} catch {
				if (!disposed) {
					failedAttempts++;
					if (failedAttempts >= 2 && onSessionLost) {
						onSessionLost();
						return;
					}
					statusText = 'Reconnecting...';
					reconnectTimer = setTimeout(connect, 1500);
				}
			}
		}

		const resizeObserver = new ResizeObserver((entries) => {
			for (const entry of entries) {
				const { width, height } = entry.contentRect;
				if (width <= 0 || height <= 0) continue;
				if (resizeTimer) clearTimeout(resizeTimer);
				resizeTimer = setTimeout(() => {
					sendResizeIfNeeded(false);
				}, 80);
			}
		});
		resizeObserver.observe(targetContainer);

		function mapMouseButton(btn: number) {
			if (btn === 0) return 0;
			if (btn === 2) return 1;
			if (btn === 1) return 2;
			return btn;
		}

		function flushPointerMoveImmediate() {
			if (pointerMoveRaf) {
				cancelAnimationFrame(pointerMoveRaf);
				pointerMoveRaf = 0;
			}
			if (pendingPointerMove) {
				sendJson({ type: 'mouseMove', x: pendingPointerMove.x, y: pendingPointerMove.y });
				pendingPointerMove = null;
			}
		}

		const onPointerMove = (e: PointerEvent) => {
			const rect = targetCanvas.getBoundingClientRect();
			pendingPointerMove = {
				x: (e.clientX - rect.left) / currentUiScale,
				y: (e.clientY - rect.top) / currentUiScale
			};
			if (!pointerMoveRaf) {
				pointerMoveRaf = requestAnimationFrame(() => {
					pointerMoveRaf = 0;
					if (pendingPointerMove) {
						sendJson({ type: 'mouseMove', x: pendingPointerMove.x, y: pendingPointerMove.y });
						pendingPointerMove = null;
					}
				});
			}
		};

		const onPointerDown = (e: PointerEvent) => {
			targetCanvas.focus();
			targetCanvas.setPointerCapture(e.pointerId);
			const rect = targetCanvas.getBoundingClientRect();
			pendingPointerMove = {
				x: (e.clientX - rect.left) / currentUiScale,
				y: (e.clientY - rect.top) / currentUiScale
			};
			flushPointerMoveImmediate();
			sendJson({ type: 'mouseButton', button: mapMouseButton(e.button), down: true });
		};

		const onPointerUp = (e: PointerEvent) => {
			flushPointerMoveImmediate();
			sendJson({ type: 'mouseButton', button: mapMouseButton(e.button), down: false });
		};

		const onContextMenu = (e: MouseEvent) => e.preventDefault();

		const onWheel = (e: WheelEvent) => {
			e.preventDefault();
			flushPointerMoveImmediate();
			const scale = e.deltaMode === 1 ? 1.0 : 1.0 / 100.0;
			sendJson({
				type: 'mouseWheel',
				dx: -e.deltaX * scale,
				dy: -e.deltaY * scale
			});
		};

		const onCompositionStart = () => {
			isComposing = true;
		};

		const onCompositionEnd = (e: CompositionEvent) => {
			isComposing = false;
			if (e.data) {
				for (const ch of e.data) {
					sendJson({ type: 'charInput', codePoint: ch.codePointAt(0) });
				}
			}
		};

		const onKeyDown = (e: KeyboardEvent) => {
			const isPaste = (e.ctrlKey || e.metaKey) && e.code === 'KeyV';
			if (!isPaste) {
				e.preventDefault();
			}
			sendJson({
				type: 'key',
				code: e.code,
				down: true,
				repeat: e.repeat,
				ctrl: e.ctrlKey,
				shift: e.shiftKey,
				alt: e.altKey,
				meta: e.metaKey
			});
			if (!isComposing && e.key && e.key.length === 1 && !e.ctrlKey && !e.metaKey && !e.altKey) {
				sendJson({ type: 'charInput', codePoint: e.key.codePointAt(0) });
			}
		};

		const onKeyUp = (e: KeyboardEvent) => {
			e.preventDefault();
			sendJson({
				type: 'key',
				code: e.code,
				down: false,
				repeat: false,
				ctrl: e.ctrlKey,
				shift: e.shiftKey,
				alt: e.altKey,
				meta: e.metaKey
			});
		};

		const onPaste = (e: ClipboardEvent) => {
			const text = e.clipboardData ? e.clipboardData.getData('text/plain') : '';
			if (text) {
				sendJson({ type: 'clipboardPaste', text });
			}
			sendJson({
				type: 'key',
				code: 'KeyV',
				down: true,
				repeat: false,
				ctrl: true,
				shift: false,
				alt: false,
				meta: false
			});
			sendJson({
				type: 'key',
				code: 'KeyV',
				down: false,
				repeat: false,
				ctrl: true,
				shift: false,
				alt: false,
				meta: false
			});
		};

		const onBlur = () => sendJson({ type: 'focus', focused: false });
		const onFocus = () => sendJson({ type: 'focus', focused: true });

		targetCanvas.addEventListener('pointermove', onPointerMove);
		targetCanvas.addEventListener('pointerdown', onPointerDown);
		targetCanvas.addEventListener('pointerup', onPointerUp);
		targetCanvas.addEventListener('contextmenu', onContextMenu);
		targetCanvas.addEventListener('wheel', onWheel, { passive: false });
		targetCanvas.addEventListener('compositionstart', onCompositionStart);
		targetCanvas.addEventListener('compositionend', onCompositionEnd);
		targetCanvas.addEventListener('keydown', onKeyDown);
		targetCanvas.addEventListener('keyup', onKeyUp);
		targetCanvas.addEventListener('paste', onPaste);
		targetCanvas.addEventListener('blur', onBlur);
		targetCanvas.addEventListener('focus', onFocus);

		connect();

		return () => {
			disposed = true;
			if (reconnectTimer) clearTimeout(reconnectTimer);
			if (resizeTimer) clearTimeout(resizeTimer);
			if (pointerMoveRaf) cancelAnimationFrame(pointerMoveRaf);
			resizeObserver.disconnect();
			targetCanvas.removeEventListener('pointermove', onPointerMove);
			targetCanvas.removeEventListener('pointerdown', onPointerDown);
			targetCanvas.removeEventListener('pointerup', onPointerUp);
			targetCanvas.removeEventListener('contextmenu', onContextMenu);
			targetCanvas.removeEventListener('wheel', onWheel);
			targetCanvas.removeEventListener('compositionstart', onCompositionStart);
			targetCanvas.removeEventListener('compositionend', onCompositionEnd);
			targetCanvas.removeEventListener('keydown', onKeyDown);
			targetCanvas.removeEventListener('keyup', onKeyUp);
			targetCanvas.removeEventListener('paste', onPaste);
			targetCanvas.removeEventListener('blur', onBlur);
			targetCanvas.removeEventListener('focus', onFocus);
			try {
				ws?.close();
			} catch {
				// Ignore
			}
			ws = null;
		};
	}
</script>

<div bind:this={containerEl} class="relative w-full h-full bg-[#1e1e1e] overflow-hidden">
	<canvas
		bind:this={canvas}
		tabindex="0"
		class="block outline-none"
	></canvas>
	<input bind:this={filePicker} type="file" class="hidden" />
	{#if !hasFirstFrame && (!statusText || statusText === 'Connecting...' || statusText === 'Reconnecting...')}
		<div class="pointer-events-none absolute inset-0 flex items-center justify-center bg-[#1e1e1e]">
			<InitializingIndicator label={statusText === 'Reconnecting...' ? 'Reconnecting' : 'Initializing'} />
		</div>
	{:else if statusText}
		<div class="pointer-events-none absolute top-3 left-1/2 -translate-x-1/2 rounded-md border border-zinc-700/80 bg-zinc-900/90 px-3 py-1 text-xs text-zinc-200 shadow-lg">
			{statusText}
		</div>
	{/if}
</div>
