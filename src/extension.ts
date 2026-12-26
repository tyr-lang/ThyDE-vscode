import * as vscode from 'vscode';
import * as path from 'path';
import * as fs from 'fs';
import * as os from 'os';
import * as childProcess from 'child_process';
import { LanguageClient, LanguageClientOptions, ServerOptions, ErrorHandlerResult, CloseHandlerResult, ErrorAction, CloseAction } from 'vscode-languageclient/node';

let client: LanguageClient;
let outputChannel: vscode.OutputChannel;

// Token type indices matching SemanticTokensHandler.TOKEN_TYPES
const TOKEN_TYPE_COUNT = 46;

// Index of the "test.fail" token type in SemanticTokensHandler.TOKEN_TYPES
const TEST_FAIL_TOKEN_TYPE = 39;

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
    { from: 44, to: 44, tier: 1 },  // keyword.bool (true/false, like numbers)
    { from: 0, to: 0, tier: 2 },    // variable
    { from: 6, to: 8, tier: 2 },    // enumMember/parameter/property
    { from: 40, to: 40, tier: 2 },  // placementTarget
    { from: 27, to: 32, tier: 3 },  // operators
    { from: 24, to: 24, tier: 4 },  // comment
    { from: 34, to: 35, tier: 4 },  // comment.tag/comment.doc
    { from: 41, to: 41, tier: 4 },  // punctuation
];

// Fixed harmonious palette for the 'ThyDE dark' color theme.
// Background #202020, foreground #FFFFFF. Family hues: an orange keyword
// family with no brown (all keyword oranges are vivid or light, never dark
// orange) — 'def' is the center/plain orange (most common form), keywords in
// bodies (control, storage) are light orange, and 'new'/'delete'/'deleteDef'
// form a red-leaning gradient (destructor definition leaning most);
// keyword.as (':') is a very light purple because its semantics is close to
// types. Further families: function/method calls are light yellow, halfway
// to white from their definition color (the previous dark yellow looked
// brownish), purple types, light blue parameters and very light blue
// operators, purple-leaning '<:' subtyping operator, green-to-teal numbers and
// strings/chars; true/false use a teal close to the number color, null uses
// intense orange from the keyword family,
// grey-green comments, light grey variable uses — variable definitions are
// blue, more intense than parameter definitions. Brackets get no decoration
// at all; VS Code's bracket pair
// coloring shows through. No near-white colors otherwise: everything is
// either saturated or mid-bright, so uncolored text would be noticeable.
// Every one of the 92 colors (46 uses +
// 46 declarations) is pairwise distinct by at least 5% on one HSV channel
// (hue >= 18 deg, or S/V >= 5 points) — verified by a generator script.
// Exception: placementTarget (40) intentionally shares the field definition
// (property, 8) color — a placement target is a field definition, and its
// previous light blue was easily confused with the parameter color.
// Declaration variants are more intense. number.suffix is the (brighter)
// number color faded 2/3 into the background.
const DARK_THEME_USE = [
    '#bdbdbd', // 0 variable
    '#f3e9ae', // 1 function call (halfway to white from the definition color)
    '#f3e8a2', // 2 method call (halfway to white from the definition color)
    '#956bb3', // 3 class
    '#8d59b3', // 4 interface
    '#8647b3', // 5 enum
    '#7e36b3', // 6 enumMember
    '#6291b3', // 7 parameter (light blue)
    '#7cbabf', // 8 property (light teal)
    '#aa7acc', // 9 namespace
    '#a266cc', // 10 type
    '#f7ce6e', // 11 keyword.storage (light yellow-orange)
    '#f0aa42', // 12 keyword.typeDecl (vivid orange)
    '#f1d255', // 13 keyword.visibility (yellow-orange)
    '#fbb76a', // 14 keyword.control (light orange — keywords in bodies)
    '#d9822b', // 15 keyword.literal (null — intense orange from the keyword family)
    '#f38516', // 16 keyword.def (center orange — most common form)
    '#f6874c', // 17 keyword.new (red-leaning orange)
    '#ff7a59', // 18 keyword.delete call (brighter and greyer than the delete definition)
    '#e6ac19', // 19 keyword.member (golden orange)
    '#f5b984', // 20 keyword.with (light orange)
    '#f0d194', // 21 keyword.extern (very light orange-yellow)
    '#d1aaf8', // 22 keyword.as (very light purple — semantics close to types)
    '#e5d56c', // 23 keyword.test (light yellow)
    '#73806c', // 24 comment
    '#68a653', // 25 string
    '#70ccbd', // 26 number (brighter)
    '#8fabbf', // 27 operator (very light blue)
    '#7ca3bf', // 28 operator.placement
    '#9b69bf', // 29 operator.extends (purple lean — subtyping)
    '#699bbf', // 30 operator.assign
    '#5693bf', // 31 operator.varargs
    '#a3c2d9', // 32 operator.definition (very light blue)
    '#f15027', // 33 keyword.deleteDef (red-leaning — most of the keyword group)
    '#6bb377', // 34 comment.tag
    '#80a67c', // 35 comment.doc
    '#8c8c8c', // 36 test.pending
    '#39bf66', // 37 test.pass
    '#e6d522', // 38 test.skip
    '#d92121', // 39 test.fail
    '#7cbabf', // 40 placementTarget (field definition color, same as property)
    '#4c5459', // 41 punctuation (faded blue-grey)
    '#a6a6a6', // 42 bracket (unused — brackets are not decorated, VS Code colors them)
    '#3b5954', // 43 number.suffix (faded 2/3 into background)
    '#7be0d3', // 44 keyword.bool (true/false — teal close to the number color)
    '#e6d522', // 45 test.compiled (yellow)
];
const DARK_THEME_DECL = [
    '#33aaff', // 0 variable declaration (blue, more intense than parameter definitions)
    '#e6d35c', // 1 function
    '#e6d045', // 2 method
    '#b673e6', // 3 class
    '#ac5ce6', // 4 interface
    '#a345e6', // 5 enum
    '#992ee6', // 6 enumMember
    '#67b1e6', // 7 parameter
    '#85e9f2', // 8 property
    '#ca80ff', // 9 namespace
    '#bf66ff', // 10 type
    '#f4c734', // 11 keyword.storage
    '#fbb956', // 12 keyword.typeDecl
    '#fbde6a', // 13 keyword.visibility
    '#ffc685', // 14 keyword.control
    '#ff8000', // 15 keyword.literal
    '#ff9429', // 16 keyword.def
    '#ff9861', // 17 keyword.new
    '#ff9980', // 18 keyword.delete call (brighter and greyer than the delete definition)
    '#f2b10d', // 19 keyword.member
    '#fcc99c', // 20 keyword.with
    '#f7daa1', // 21 keyword.extern
    '#cb88fc', // 22 keyword.as
    '#f0e04c', // 23 keyword.test
    '#95b386', // 24 comment
    '#77d957', // 25 string
    '#73ffe8', // 26 number
    '#9dcff2', // 27 operator
    '#85c5f2', // 28 operator.placement
    '#a762d9', // 29 operator.extends
    '#6dbbf2', // 30 operator.assign
    '#55b1f2', // 31 operator.varargs
    '#a6daff', // 32 operator.definition
    '#fd613a', // 33 keyword.deleteDef
    '#73e686', // 34 comment.tag
    '#93d98d', // 35 comment.doc
    '#a69595', // 36 test.pending
    '#2bd965', // 37 test.pass
    '#ffeb0d', // 38 test.skip
    '#f20c0c', // 39 test.fail
    '#85e9f2', // 40 placementTarget (field definition color, same as property)
    '#566773', // 41 punctuation
    '#bfacac', // 42 bracket (unused — brackets are not decorated, VS Code colors them)
    '#40736a', // 43 number.suffix
    '#59ffe3', // 44 keyword.bool
    '#ffeb0d', // 45 test.compiled (yellow)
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
        const use: vscode.DecorationRenderOptions[] = DARK_THEME_USE.map(color => ({ color }));
        const declaration: vscode.DecorationRenderOptions[] = DARK_THEME_DECL.map(color => ({ color }));
        // Brackets are not decorated; VS Code's bracket pair coloring
        // (grey in the 'ThyDE dark' theme) shows through instead.
        use[42] = {};
        declaration[42] = {};
        return { use, declaration };
    }

    const kind = vscode.window.activeColorTheme.kind;
    const isDark = kind === vscode.ColorThemeKind.Dark || kind === vscode.ColorThemeKind.HighContrast;

    const useColors: vscode.DecorationRenderOptions[] = [];
    const declColors: vscode.DecorationRenderOptions[] = [];

    for (let i = 0; i < TOKEN_TYPE_COUNT; i++) {
        if (i === 42) {
            // Brackets: no decoration, so VS Code's bracket pair rainbow
            // coloring shows through (ThyDE dark paints them neutral grey
            // via the fixed palette instead).
            useColors.push({});
            declColors.push({});
            continue;
        }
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
    // 36: test.pending (grey), 37: test.pass (green), 38: test.skip (yellow),
    // 39: test.fail (red), 45: test.compiled (yellow)
    const testStatusColors: Record<number, { dark: string; light: string }> = {
        36: { dark: '#808080', light: '#6E7681' }, // pending — grey
        37: { dark: '#4EC9B0', light: '#1A7F37' }, // pass — green
        38: { dark: '#DCDCAA', light: '#9A6700' }, // skip — yellow
        39: { dark: '#F14C4C', light: '#CF222E' }, // fail — red
        45: { dark: '#DCDCAA', light: '#9A6700' }, // compiled — yellow
    };
    for (const [idx, colors] of Object.entries(testStatusColors)) {
        const i = parseInt(idx);
        useColors[i] = { color: isDark ? colors.dark : colors.light };
        declColors[i] = { color: isDark ? colors.dark : colors.light };
    }

    // Placement targets use the field definition (property) color, as in the
    // fixed 'ThyDE dark' palette — not their own generated rainbow color.
    useColors[40] = useColors[8];
    declColors[40] = declColors[8];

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
    const compilerPath = resolveCompilerPath(compilerConfig.get<string>('path', 'tyr'));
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
            // Stable working directory: the extension install directory can be
            // replaced during upgrades, which breaks spawned processes (tyr).
            cwd: os.homedir(),
            env: { ...process.env }
        }
    };

    // Client options
    const clientOptions: LanguageClientOptions = {
        documentSelector: [{ scheme: 'file', language: 'tyr' }],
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

let failedTestDecorationType: vscode.TextEditorDecorationType | undefined;

/** Decoration that renders failed test tokens bold. */
function getFailedTestDecorationType(): vscode.TextEditorDecorationType {
    if (!failedTestDecorationType) {
        failedTestDecorationType = vscode.window.createTextEditorDecorationType({
            fontWeight: 'bold'
        });
    }
    return failedTestDecorationType;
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
            editor.setDecorations(getFailedTestDecorationType(), [
                ...useRanges[TEST_FAIL_TOKEN_TYPE],
                ...declRanges[TEST_FAIL_TOKEN_TYPE]
            ]);
        }
    }
}

/**
 * Resolve a bare compiler executable name to an absolute path using the user's
 * login/interactive shell. VS Code's own environment may lack the PATH
 * customizations from shell rc files (~/.bashrc etc.), so a bare name like
 * 'tyr' might not be spawnable even though it works in the user's bash.
 */
function resolveCompilerPath(compilerPath: string): string {
    if (compilerPath.includes('/')) {
        return compilerPath;
    }
    try {
        const result = childProcess.spawnSync(
            'bash', ['-l', '-i', '-c', 'command -v "$1"', '_', compilerPath],
            { encoding: 'utf-8' }
        );
        if (result.status === 0 && result.stdout) {
            const resolved = result.stdout.trim().split(/\r?\n/)[0].trim();
            if (resolved) {
                return resolved;
            }
        }
    } catch {
        // fall through and use the original name
    }
    return compilerPath;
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
    if (failedTestDecorationType) {
        failedTestDecorationType.dispose();
        failedTestDecorationType = undefined;
    }
    if (!client) {
        return undefined;
    }
    return client.stop();
}
