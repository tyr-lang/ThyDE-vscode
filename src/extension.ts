import * as vscode from 'vscode';
import * as path from 'path';
import * as fs from 'fs';
import * as childProcess from 'child_process';
import { LanguageClient, LanguageClientOptions, ServerOptions, ErrorHandlerResult, CloseHandlerResult, ErrorAction, CloseAction } from 'vscode-languageclient/node';

let client: LanguageClient;
let outputChannel: vscode.OutputChannel;

export function activate(context: vscode.ExtensionContext) {
    outputChannel = vscode.window.createOutputChannel('ThyDE Language Server');
    context.subscriptions.push(outputChannel);

    // 👇 Konfiguration laden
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

    // 👇 Prüfe, ob Server-JAR existiert
    if (!fs.existsSync(serverPath)) {
        vscode.window.showErrorMessage(
            `ThyDE Server JAR nicht gefunden: ${serverPath}. ` +
            `Führe 'npm run build:server' aus, um den Server zu bauen.`
        );
        return;
    }

    // 👇 Prüfe Tyr-Compiler
    if (compilerEnabled) {
        checkTyrCompiler(compilerPath, compilerConfig);
    }

    // 👇 Server-Startoptionen
    const serverOptions: ServerOptions = {
        command: 'java',
        args: [...javaArgs, '-jar', serverPath],
        options: {
            cwd: context.extensionPath,
            env: { ...process.env }
        }
    };

    // 👇 Client-Optionen
    const clientOptions: LanguageClientOptions = {
        documentSelector: [{ scheme: 'file', language: 'tyr' }],
        synchronize: {
            fileEvents: vscode.workspace.createFileSystemWatcher('**/*.tyr'),
        },
        outputChannel: outputChannel,
        errorHandler: {
            error: (error: Error, message: any, count: number | undefined): ErrorHandlerResult => {
                outputChannel.appendLine(`[ERROR] ${error.message}`);
                vscode.window.showErrorMessage(`ThyDE Server Fehler: ${error.message}`);
                return { action: ErrorAction.Continue };
            },
            closed: (): CloseHandlerResult => {
                outputChannel.appendLine('[INFO] Server wurde beendet.');
                return { action: CloseAction.DoNotRestart };
            }
        },
        initializationOptions: {
            compilerPath: compilerPath,
            compilerEnabled: compilerEnabled,
            autoExecuteTests: autoExecuteTests
        }
    };

    // 👇 Client erstellen und starten
    client = new LanguageClient(
        'thyde',
        'ThyDE Language Server',
        serverOptions,
        clientOptions
    );

    client.start().catch(err => {
        outputChannel.appendLine(`[STARTUP ERROR] ${err}`);
        vscode.window.showErrorMessage(
            `Fehler beim Starten des ThyDE Servers: ${err}. ` +
            `Stelle sicher, dass Java 17+ installiert ist.`
        );
    });

    // 👇 Befehl zum Neustarten
    context.subscriptions.push(
        vscode.commands.registerCommand('thyde.restartServer', () => {
            if (client) {
                outputChannel.appendLine('[INFO] Starte Server neu...');
                client.restart();
            }
        })
    );

    // 👇 Befehl zum erneuten Ausführen von Tests (von CodeLens)
    context.subscriptions.push(
        vscode.commands.registerCommand('thyde.runTest', async (testFullName?: string) => {
            const editor = vscode.window.activeTextEditor;
            if (!editor || editor.document.languageId !== 'tyr') {
                vscode.window.showWarningMessage('Kein Tyr-Dokument aktiv.');
                return;
            }
            const uri = editor.document.uri.toString();
            outputChannel.appendLine(`[INFO] Führe Tests erneut aus für: ${uri}${testFullName ? ' (' + testFullName + ')' : ''}`);
            if (client) {
                client.sendNotification('thyde/runTests', { uri });
            }
        })
    );

    outputChannel.appendLine('[INFO] ThyDE Language Client aktiviert.');
    outputChannel.show();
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
        outputChannel.appendLine(`[INFO] Tyr-Compiler gefunden: ${result.stdout?.trim() || compilerPath}`);
    } catch (error) {
        outputChannel.appendLine(`[WARN] Tyr-Compiler nicht gefunden unter: ${compilerPath}`);
        vscode.window.showWarningMessage(
            `Der Tyr-Compiler ('${compilerPath}') wurde nicht gefunden. ` +
            `Fehlererkennung ist deaktiviert. Installiere den Compiler oder passe den Pfad in den Einstellungen an.`,
            { title: 'Einstellungen öffnen' }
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
