export type ConfigFieldType = 'boolean' | 'string' | 'number' | 'string[]';
export type ConfigPathPickerMode = 'dir' | 'any';

export interface ConfigFieldSchema {
	key: string;
	label: string;
	description: string;
	type: ConfigFieldType;
	defaultValue: boolean | string | number | string[];
	placeholder?: string | null;
	stripLeadingDot?: boolean;
	pathPicker?: ConfigPathPickerMode | null;
}

export interface PluginConfigSectionSchema {
	title?: string | null;
	description?: string | null;
	pathFields?: ConfigFieldSchema[];
	settingFields?: ConfigFieldSchema[];
}

export interface ConfigSchema {
	title: string;
	subtitle?: string;
	fields: ConfigFieldSchema[];
	hiddenKeys?: string[];
	pluginSchemas?: Record<string, PluginConfigSectionSchema>;
}

export const DEFAULT_WORKSPACE_CONFIG_SCHEMA: ConfigSchema = {
	title: 'Workspace Settings',
	subtitle: 'Project configuration backed by eocvsim_workspace.json.',
	hiddenKeys: ['schemaVersion', 'eocvSimVersion'],
	fields: [
		{
			key: 'javaCompilationEnabled',
			label: 'Java Compilation',
			description: 'Compile and hot-reload Java pipelines inside this workspace.',
			type: 'boolean',
			defaultValue: true
		},
		{
			key: 'sourcesPath',
			label: 'Sources Path',
			description: 'Relative directory containing Java pipeline sources.',
			type: 'string',
			defaultValue: '.',
			pathPicker: 'dir'
		},
		{
			key: 'resourcesPath',
			label: 'Resources Path',
			description: 'Relative directory for workspace resources.',
			type: 'string',
			defaultValue: '.',
			pathPicker: 'dir'
		},
		{
			key: 'excludedPaths',
			label: 'Excluded Paths',
			description: 'Relative paths ignored during workspace indexing and compilation.',
			type: 'string[]',
			defaultValue: [],
			placeholder: 'e.g. build/ or scratch/',
			pathPicker: 'any'
		},
		{
			key: 'excludedFileExtensions',
			label: 'Excluded File Extensions',
			description: 'File extensions skipped by the workspace loader (without leading dot).',
			type: 'string[]',
			defaultValue: [],
			placeholder: 'e.g. tmp, bak',
			stripLeadingDot: true
		}
	],
	pluginSchemas: {}
};
