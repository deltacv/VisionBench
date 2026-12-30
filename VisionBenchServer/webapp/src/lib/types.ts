export interface PipelineControlInfo {
	ownerNamespace: string;
	ownerLabel: string;
	reason: string;
	ttlMs: number;
	expiresAtMs: number;
	canRelease: boolean;
}

export interface Status {
	version: string;
	mjpegPort: number;
	activePipeline: string;
	activePipelineIndex: number;
	activeSource: string | null;
	paused: boolean;
	overlay: boolean;
	buildRunning: boolean;
	fps: number;
	pipelineMs: number;
	overheadMs: number;
	pipelineControl?: PipelineControlInfo | null;
}

export interface PipelineActionInfo {
	label: string;
	icon?: string | null;
	tooltip?: string | null;
	confirmMessage?: string | null;
	destructive?: boolean;
	submitLabel?: string;
	fields?: WorkspaceActionFieldInfo[];
}

export interface PipelineInfo {
	index: number;
	name: string;
	fullName: string;
	source: string;
	action?: PipelineActionInfo | null;
}

export interface TunableValueInfo {
	index: number;
	value: string;
}

export interface TunableFieldInfo {
	name: string;
	type: string;
	allowMode: string;
	values: TunableValueInfo[];
}

export interface SourceItemInfo {
	name: string;
	type: string;
	isDefault: boolean;
}

export interface CameraModeInfo {
	width: number;
	height: number;
	fps: number;
	pixelFormat: string;
}

export interface CameraDeviceInfo {
	dev: number;
	name: string;
	path: string;
	vendorId: number;
	productId: number;
	suggestedName: string;
	modes: CameraModeInfo[];
}

export interface EnumOption {
	name: string;
	label: string;
}

export interface ConfigData {
	pauseOnImages: boolean;
	webcamOpenTimeoutSec: number;
	webcamNewFrameTimeoutSec: number;
	pipelineTimeout: string;
	pipelineMaxFps: string;
	videoRecordingSize: { width: number; height: number };
	videoRecordingFps: string;
	autoAcceptSuperAccessOnTrusted: boolean;
	workspacePath: string;
	options: {
		pipelineFps: EnumOption[];
		pipelineTimeout: EnumOption[];
	};
}

export interface WorkspaceTemplateInfo {
	id: string;
	name: string;
	description: string;
}

export interface WorkspaceActionOptionInfo {
	value: string;
	label: string;
}

export interface WorkspaceActionFieldInfo {
	type: 'text' | 'textarea' | 'number' | 'select' | 'checkbox' | 'file';
	id: string;
	label: string;
	required: boolean;
	placeholder?: string;
	defaultValue?: string | number | boolean;
	min?: number | null;
	max?: number | null;
	step?: number;
	integerOnly?: boolean;
	rows?: number;
	monospace?: boolean;
	minLength?: number;
	maxLength?: number;
	options?: WorkspaceActionOptionInfo[];
	acceptExtensions?: string[];
}

export interface WorkspaceActionInfo {
	id: string;
	title: string;
	icon?: string | null;
	owner: string;
	description?: string;
	submitLabel?: string;
	confirmMessage?: string | null;
	destructive?: boolean;
	fields?: WorkspaceActionFieldInfo[];
}

export interface ProjectListItem {
	name: string;
	isActive: boolean;
	hasConfig: boolean;
}

export interface WorkspaceRecoveryItemInfo {
	id: string;
	label: string;
	path: string;
	timestampMs: number;
	owner: string;
}

export interface WorkspaceData {
	name: string;
	isDefault: boolean;
	javaCompilationEnabled: boolean;
	sourcesPath: string;
	resourcesPath: string;
	buildRunning: boolean;
	projects: ProjectListItem[];
	templates: WorkspaceTemplateInfo[];
	actions: WorkspaceActionInfo[];
	recoveryItems?: WorkspaceRecoveryItemInfo[];
}

export interface SuperAccessPromptInfo {
	id: number;
	pluginName: string;
	reason: string;
	untrusted: boolean;
	authorityName: string | null;
}
