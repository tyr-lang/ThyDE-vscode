import * as vscode from 'vscode';
import * as path from 'path';
import * as fs from 'fs';
import * as childProcess from 'child_process';
import { LanguageClient, LanguageClientOptions, ServerOptions, ErrorHandlerResult, CloseHandlerResult, ErrorAction, CloseAction } from 'vscode-languageclient/node';

let client: LanguageClient;
let outputChannel: vscode.OutputChannel;

// Token type indices matching SemanticTokensHandler.TOKEN_TYPES
const TOKEN_TYPE_COUNT = 42;

// Modifier bit 0 = declaration (set by server for definitions)
const MOD_DECLARATION = 1;

// Store decoded tokens per URI for reapplication on editor changes
interface DecodedTokens {
    useRanges: vscode.Range[][];
    declRanges: vscode.Range[][];
}
const tokenCache = new Map<string, DecodedTokens>();

let useDecorationTypes: vscode.TextEditorDecorationType[] = [];
let declarationDecorationTypes: vscode.TextEditorDecorationType[] = [];

// Generate clearly distinct colors using golden-ratio hue spacing.
// Even spacing collides once hues wrap past 360° (22.5° step collides every
// 16 indices, e.g. token types 16 and 32 got identical colors); the golden
// angle keeps consecutive hues far apart.
//
// Hues alone were not enough to tell categories apart, so each category also
// gets its own brightness tier (lightness + saturation). Tier 0 is the most
// prominent: brightest on dark themes, darkest on light themes.
const GOLDEN_ANGLE = 137.508;
const TIER_LIGHT_DARK = [82, 72, 62, 52, 42];
const TIER_LIGHT_LIGHT = [30, 38, 46, 54, 62];
const TIER_SAT = [75, 70, 65, 55, 45];

// Token type index ranges → brightness tier
// (indices match SemanticTokensHandler.TOKEN_TYPES)
const CATEGORY_TIERS: Array<{ from: number; to: number; tier: number }> = [
    { from: 11, to: 23, tier: 0 },  // keywords
    { from: 33, to: 33, tier: 0 },  // keyword.deleteDef
    { from: 1, to: 2, tier: 1 },    // function/method
    { from: 3, to: 5, tier: 1 },    // class/interface/enum
    { from: 9, to: 10, tier: 1 },   // namespace/type
    { from: 25, to: 26, tier: 1 },  // string/number
    { from: 0, to: 0, tier: 2 },    // variable
    { from: 6, to: 8, tier: 2 },    // enumMember/parameter/property
    { from: 40, to: 40, tier: 2 },  // placementTarget
    { from: 27, to: 32, tier: 3 },  // operators
    { from: 24, to: 24, tier: 4 },  // comment
    { from: 34, to: 35, tier: 4 },  // comment.tag/comment.doc
    { from: 41, to: 41, tier: 4 },  // punctuation
];

// Fixed harmonious palette for the 'ThyDE dark' color theme.
// Background #202020, foreground #FFFFFF. Deliberately limited palette:
// dark orange keywords, soft gold functions, blue types/special identifiers,
// green-to-teal literals, grey-green comments, neutral variables/operators.
// Declaration variants are more intense than uses; test statuses are vivid.
const DARK_THEME_USE = [
    '#C9C9C9', // 0 variable
    '#D9B36C', // 1 function
    '#D9B36C', // 2 method
    '#569CD6', // 3 class
    '#569CD6', // 4 interface
    '#569CD6', // 5 enum
    '#569CD6', // 6 enumMember
    '#C9C9C9', // 7 parameter
    '#C9C9C9', // 8 property
    '#569CD6', // 9 namespace
    '#569CD6', // 10 type
    '#C77B3C', // 11 keyword.storage
    '#C77B3C', // 12 keyword.typeDecl
    '#C77B3C', // 13 keyword.visibility
    '#C77B3C', // 14 keyword.control
    '#6A9955', // 15 keyword.literal
    '#C77B3C', // 16 keyword.def
    '#C77B3C', // 17 keyword.new
    '#C77B3C', // 18 keyword.delete
    '#C77B3C', // 19 keyword.member
    '#C77B3C', // 20 keyword.with
    '#C77B3C', // 21 keyword.extern
    '#C77B3C', // 22 keyword.as
    '#C77B3C', // 23 keyword.test
    '#6B7668', // 24 comment
    '#6A9955', // 25 string
    '#4E9E8E', // 26 number
    '#A6A6A6', // 27 operator
    '#A6A6A6', // 28 operator.placement
    '#A6A6A6', // 29 operator.extends
    '#A6A6A6', // 30 operator.assign
    '#A6A6A6', // 31 operator.varargs
    '#A6A6A6', // 32 operator.definition
    '#C77B3C', // 33 keyword.deleteDef
    '#98C48A', // 34 comment.tag
    '#82A67C', // 35 comment.doc
    '#9AA0A6', // 36 test.pending
    '#4ADE80', // 37 test.pass
    '#FBBF24', // 38 test.skip
    '#FF5C5C', // 39 test.fail
    '#569CD6', // 40 placementTarget
    '#4A4A4A', // 41 punctuation (, ; faded towards background)
];
const DARK_THEME_DECL = [
    '#FFFFFF', // 0 variable
    '#F0C987', // 1 function
    '#F0C987', // 2 method
    '#82B8F0', // 3 class
    '#82B8F0', // 4 interface
    '#82B8F0', // 5 enum
    '#82B8F0', // 6 enumMember
    '#FFFFFF', // 7 parameter
    '#FFFFFF', // 8 property
    '#82B8F0', // 9 namespace
    '#82B8F0', // 10 type
    '#E59A56', // 11 keyword.storage
    '#E59A56', // 12 keyword.typeDecl
    '#E59A56', // 13 keyword.visibility
    '#E59A56', // 14 keyword.control
    '#8FC177', // 15 keyword.literal
    '#E59A56', // 16 keyword.def
    '#E59A56', // 17 keyword.new
    '#E59A56', // 18 keyword.delete
    '#E59A56', // 19 keyword.member
    '#E59A56', // 20 keyword.with
    '#E59A56', // 21 keyword.extern
    '#E59A56', // 22 keyword.as
    '#E59A56', // 23 keyword.test
    '#6B7668', // 24 comment
    '#8FC177', // 25 string
    '#6FC0AC', // 26 number
    '#D4D4D4', // 27 operator
    '#D4D4D4', // 28 operator.placement
    '#D4D4D4', // 29 operator.extends
    '#D4D4D4', // 30 operator.assign
    '#D4D4D4', // 31 operator.varargs
    '#D4D4D4', // 32 operator.definition
    '#E59A56', // 33 keyword.deleteDef
    '#98C48A', // 34 comment.tag
    '#82A67C', // 35 comment.doc
    '#9AA0A6', // 36 test.pending
    '#4ADE80', // 37 test.pass
    '#FBBF24', // 38 test.skip
    '#FF5C5C', // 39 test.fail
    '#82B8F0', // 40 placementTarget
    '#4A4A4A', // 41 punctuation
];

function tierOf(i: number): number {
    for (const r of CATEGORY_TIERS) {
        if (i >= r.from && i <= r.to) return r.tier;
    }
    return 2;
}

function hsl(h: number, s: number, l: number): string {
    return `hsl(${Math.round(h) % 360}, ${s}%, ${l}%)`;
}

function getDecorationRenderOptions(): { use: vscode.DecorationRenderOptions[]; declaration: vscode.DecorationRenderOptions[] } {
    // The active theme label decides which palette to use. 'ThyDE dark' gets
    // the fixed harmonious palette; 'ThyDE debug' and all other themes get
    // the generated rainbow palette (useful for extension diagnosis).
    const themeLabel = vscode.workspace
        .getConfiguration('workbench')
        .get<string>('colorTheme', '');

    if (themeLabel === 'ThyDE dark') {
        return {
            use: DARK_THEME_USE.map(color => ({ color })),
            declaration: DARK_THEME_DECL.map(color => ({ color })),
        };
    }

    const kind = vscode.window.activeColorTheme.kind;
    const isDark = kind === vscode.ColorThemeKind.Dark || kind === vscode.ColorThemeKind.HighContrast;

    const useColors: vscode.DecorationRenderOptions[] = [];
    const declColors: vscode.DecorationRenderOptions[] = [];

    for (let i = 0; i < TOKEN_TYPE_COUNT; i++) {
        const hue = (i * GOLDEN_ANGLE) % 360;
        const tier = tierOf(i);
        const useLight = isDark ? TIER_LIGHT_DARK[tier] : TIER_LIGHT_LIGHT[tier];
        useColors.push({ color: hsl(hue, TIER_SAT[tier], useLight) });
        // Declarations: same category brightness, higher saturation, hue offset
        // by half a golden angle, and a lightness step so use/decl differ in
        // brightness as well (brighter on dark themes, darker on light themes).
        const declLight = isDark
            ? Math.min(95, useLight + 10)
            : Math.max(10, useLight - 10);
        declColors.push({ color: hsl(hue + GOLDEN_ANGLE / 2, 90, declLight) });
    }

    // Test status colors — override the generated colors
    // 36: test.pending (grey), 37: test.pass (green), 38: test.skip (yellow), 39: test.fail (red)
    const testStatusColors: Record<number, { dark: string; light: string }> = {
        36: { dark: '#808080', light: '#6E7681' }, // pending — grey
        37: { dark: '#4EC9B0', light: '#1A7F37' }, // pass — green
        38: { dark: '#DCDCAA', light: '#9A6700' }, // skip — yellow
        39: { dark: '#F14C4C', light: '#CF222E' }, // fail — red
    };
    for (const [idx, colors] of Object.entries(testStatusColors)) {
        const i = parseInt(idx);
        useColors[i] = { color: isDark ? colors.dark : colors.light };
        declColors[i] = { color: isDark ? colors.dark : colors.light };
    }

    return { use: useColors, declaration: declColors };
}

export function activate(context: vscode.ExtensionContext) {
    outputChannel = vscode.window.createOutputChannel('ThyDE Language Server');
    context.subscriptions.push(outputChannel);

    // Create decoration types for semantic token highlighting
    recreateDecorationTypes();
    context.subscriptions.push({
        dispose: () => {
            for (const t of [...useDecorationTypes, ...declarationDecorationTypes]) t.dispose();
        }
    });

    // Switch palettes when the user picks another color theme
    context.subscriptions.push(
        vscode.window.onDidChangeActiveColorTheme(() => {
            recreateDecorationTypes();
            reapplyAllDecorations();
        })
    );

    // Load configuration
    const serverConfig = vscode.workspace.getConfiguration('thyde.server');
    const compilerConfig = vscode.workspace.getConfiguration('thyde.compiler');
    const testConfig = vscode.workspace.getConfiguration('thyde.test');

    const serverPath = path.join(
        context.extensionPath,
        serverConfig.get<string>('path', './server/thyde-lsp-server.jar')
    );
    const compilerPath = compilerConfig.get<string>('path', 'tyr');
    const compilerEnabled = compilerConfig.get<boolean>('enabled', true);
    const javaArgs = serverConfig.get<string[]>('javaArgs', ['-Dfile.encoding=UTF-8']);
    const autoExecuteTests = testConfig.get<boolean>('autoExecute', true);

    // Check if server JAR exists
    if (!fs.existsSync(serverPath)) {
        vscode.window.showErrorMessage(
            `ThyDE server JAR not found: ${serverPath}. ` +
            `Run 'npm run build:server' to build the server.`
        );
        return;
    }

    // Check Tyr compiler
    if (compilerEnabled) {
        checkTyrCompiler(compilerPath, compilerConfig);
    }

    // Server start options
    const serverOptions: ServerOptions = {
        command: 'java',
        args: [...javaArgs, '-jar', serverPath],
        options: {
            cwd: context.extensionPath,
            env: { ...process.env }
        }
    };

    // Client options
    const clientOptions: LanguageClientOptions = {
        documentSelector: [{ scheme: 'file', language: 'tyr' }],
        synchronize: {
            fileEvents: vscode.workspace.createFileSystemWatcher('**/*.tyr'),
        },
        outputChannel: outputChannel,
        errorHandler: {
            error: (error: Error, message: any, count: number | undefined): ErrorHandlerResult => {
                outputChannel.appendLine(`[ERROR] ${error.message}`);
                vscode.window.showErrorMessage(`ThyDE Server error: ${error.message}`);
                return { action: ErrorAction.Continue };
            },
            closed: (): CloseHandlerResult => {
                outputChannel.appendLine('[INFO] Server stopped.');
                return { action: CloseAction.DoNotRestart };
            }
        },
        initializationOptions: {
            compilerPath: compilerPath,
            compilerEnabled: compilerEnabled,
            autoExecuteTests: autoExecuteTests
        }
    };

    // Create and start client
    client = new LanguageClient(
        'thyde',
        'ThyDE Language Server',
        serverOptions,
        clientOptions
    );

    // Register notification handler for pushed semantic tokens
    client.onNotification('thyde/semanticTokens', (params: { uri: string; data: number[] }) => {
        applySemanticTokens(params.uri, params.data);
    });

    // Reapply decorations when visible editors change (e.g., split panes)
    context.subscriptions.push(
        vscode.window.onDidChangeVisibleTextEditors(() => {
            reapplyAllDecorations();
        })
    );

    const clientStarted = client.start();

    clientStarted.then(() => {
        outputChannel.appendLine(`[INFO] Language client started. Auto execute tests: ${autoExecuteTests}`);
        for (const document of vscode.workspace.textDocuments) {
            if (document.languageId === 'tyr') {
                outputChannel.appendLine(`[INFO] Tyr document open: ${document.uri.toString()}`);
            }
        }
    }).catch(err => {
        outputChannel.appendLine(`[STARTUP ERROR] ${err}`);
        vscode.window.showErrorMessage(
            `Error starting ThyDE server: ${err}. ` +
            `Make sure Java 17+ is installed.`
        );
    });

    context.subscriptions.push(
        vscode.workspace.onDidOpenTextDocument(document => {
            if (document.languageId === 'tyr') {
                outputChannel.appendLine(`[INFO] Tyr document opened: ${document.uri.toString()}`);
            }
        }),
        vscode.workspace.onDidSaveTextDocument(document => {
            if (document.languageId === 'tyr') {
                outputChannel.appendLine(`[INFO] Tyr document saved: ${document.uri.toString()}`);
            }
        })
    );

    // Restart server command
    context.subscriptions.push(
        vscode.commands.registerCommand('thyde.restartServer', () => {
            if (client) {
                outputChannel.appendLine('[INFO] Restarting server...');
                client.restart();
            }
        })
    );

    // Re-run tests command (from CodeLens)
    context.subscriptions.push(
        vscode.commands.registerCommand('thyde.runTest', async (testFullName?: string) => {
            const editor = vscode.window.activeTextEditor;
            if (!editor || editor.document.languageId !== 'tyr') {
                vscode.window.showWarningMessage('No active Tyr document.');
                return;
            }
            const uri = editor.document.uri.toString();
            outputChannel.appendLine(`[INFO] Re-running tests for: ${uri}${testFullName ? ' (' + testFullName + ')' : ''}`);
            if (client) {
                client.sendNotification('thyde/runTests', { uri });
            }
        })
    );

    outputChannel.appendLine('[INFO] ThyDE Language Client activated.');
    outputChannel.show();
}

/**
 * Recreate decoration types from the palette of the active color theme.
 * Called on activation and whenever the active color theme changes.
 */
function recreateDecorationTypes(): void {
    for (const t of useDecorationTypes) t.dispose();
    for (const t of declarationDecorationTypes) t.dispose();
    const palettes = getDecorationRenderOptions();
    useDecorationTypes = palettes.use.map(opts =>
        vscode.window.createTextEditorDecorationType(opts)
    );
    declarationDecorationTypes = palettes.declaration.map(opts =>
        vscode.window.createTextEditorDecorationType(opts)
    );
}

/**
 * Decode LSP delta-encoded semantic tokens, cache them, and apply as decorations.
 * Data format: [deltaLine, deltaStart, length, tokenType, modifiers, ...]
 */
function applySemanticTokens(uri: string, data: number[]): void {
    if (!data || data.length === 0 || data.length % 5 !== 0) {
        outputChannel.appendLine(`[WARN] Invalid semantic tokens data for ${uri}: length=${data?.length}`);
        return;
    }

    const useRanges: vscode.Range[][] = Array.from(
        { length: TOKEN_TYPE_COUNT }, () => []
    );
    const declRanges: vscode.Range[][] = Array.from(
        { length: TOKEN_TYPE_COUNT }, () => []
    );

    let line = 0;
    let startChar = 0;

    for (let i = 0; i < data.length; i += 5) {
        const deltaLine = data[i];
        const deltaStart = data[i + 1];
        const length = data[i + 2];
        const tokenType = data[i + 3];
        const modifiers = data[i + 4];
        const isDeclaration = (modifiers & MOD_DECLARATION) !== 0;

        line += deltaLine;
        if (deltaLine === 0) {
            startChar += deltaStart;
        } else {
            startChar = deltaStart;
        }

        if (tokenType >= 0 && tokenType < TOKEN_TYPE_COUNT && length > 0) {
            const range = new vscode.Range(line, startChar, line, startChar + length);
            if (isDeclaration) {
                declRanges[tokenType].push(range);
            } else {
                useRanges[tokenType].push(range);
            }
        }
    }

    // Cache for reapplication on editor changes
    tokenCache.set(uri, { useRanges, declRanges });

    applyDecorationsToEditor(uri, useRanges, declRanges);

    outputChannel.appendLine(
        `[DEBUG] Applied semantic tokens to ${uri}: ${data.length / 5} tokens`
    );
}

/**
 * Reapply cached decorations to all visible editors.
 * Called when visible editors change (split panes, tab switches, etc.)
 */
function reapplyAllDecorations(): void {
    for (const editor of vscode.window.visibleTextEditors) {
        const uri = editor.document.uri.toString();
        const cached = tokenCache.get(uri);
        if (cached) {
            applyDecorationsToEditor(uri, cached.useRanges, cached.declRanges);
        }
    }
}

/**
 * Apply decorations for a specific URI to all matching visible editors.
 */
function applyDecorationsToEditor(uri: string, useRanges: vscode.Range[][], declRanges: vscode.Range[][]): void {
    for (const editor of vscode.window.visibleTextEditors) {
        if (editor.document.uri.toString() === uri) {
            for (let tokenType = 0; tokenType < TOKEN_TYPE_COUNT; tokenType++) {
                editor.setDecorations(useDecorationTypes[tokenType], useRanges[tokenType]);
                editor.setDecorations(declarationDecorationTypes[tokenType], declRanges[tokenType]);
            }
        }
    }
}

function checkTyrCompiler(compilerPath: string, config: vscode.WorkspaceConfiguration) {
    try {
        const result = childProcess.spawnSync(compilerPath, ['--version'], { encoding: 'utf-8' });
        if (result.error) {
            throw result.error;
        }
        if (result.status !== 0) {
            throw new Error(`Exit code: ${result.status}`);
        }
        outputChannel.appendLine(`[INFO] Tyr compiler found: ${result.stdout?.trim() || compilerPath}`);
    } catch (error) {
        outputChannel.appendLine(`[WARN] Tyr compiler not found at: ${compilerPath}`);
        vscode.window.showWarningMessage(
            `Tyr compiler ('${compilerPath}') not found. ` +
            `Error detection is disabled. Install the compiler or adjust the path in settings.`,
            { title: 'Open Settings' }
        ).then(selection => {
            if (selection) {
                vscode.commands.executeCommand('workbench.action.openSettings', 'thyde.compiler.path');
            }
        });
    }
}

export function deactivate(): Thenable<void> | undefined {
    if (!client) {
        return undefined;
    }
    return client.stop();
}
