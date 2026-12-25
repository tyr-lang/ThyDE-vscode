package org.thyde.lsp.handlers;

import org.eclipse.lsp4j.DocumentSymbol;
import org.eclipse.lsp4j.Range;
import org.eclipse.lsp4j.SymbolKind;
import ogss.common.java.api.Mode;
import tyr.tooling.sdk.ast.*;

import java.io.File;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Provides document symbols for the VS Code Outline view.
 *
 * Uses the AAST via the Tooling SDK: top-level definitions come from the
 * FileNode defs, members of types from TypeWithMembers.members and enum
 * members from EnumDef.instances. Additionally, top-level functions, tests
 * and variables are collected from the SDK pools (skipping anything that is
 * contained in a type, since those are already covered via getMembers()).
 */
public class DocumentSymbolHandler {

    public List<DocumentSymbol> getDocumentSymbols(String uri, String projectRoot, String documentText) {
        List<DocumentSymbol> symbols = new ArrayList<>();
        if (documentText == null || documentText.isEmpty() || projectRoot == null) {
            return symbols;
        }
        String[] lines = documentText.split("\n", -1);
        try {
            Path filePath = Paths.get(new URI(uri));
            String targetFileName = filePath.getFileName().toString();
            String targetBaseName = targetFileName.endsWith(".tyr")
                ? targetFileName.substring(0, targetFileName.length() - 4)
                : targetFileName;
            Path projectPath = Paths.get(projectRoot);
            if (!Files.exists(projectPath)) {
                return symbols;
            }
            List<Path> aastFiles;
            try (var files = Files.list(projectPath)) {
                aastFiles = files
                    .filter(p -> p.toString().endsWith(".aast.sg") || p.toString().endsWith(".aast"))
                    .collect(Collectors.toList());
            }
            System.err.println("[DEBUG] documentSymbol: " + uri + " projectPath: " + projectPath
                + " AAST files: " + aastFiles.size());
            Set<String> seen = new HashSet<>();
            for (Path aastFile : aastFiles) {
                try {
                    OGFile ogFile = OGFile.open(aastFile.toFile(), Mode.Read);
                    collect(ogFile, targetFileName, targetBaseName, lines, symbols, seen);
                } catch (Exception e) {
                    System.err.println("[DEBUG] Error reading AAST file " + aastFile + ": " + e.getMessage());
                }
            }
        } catch (Exception e) {
            System.err.println("[ERROR] Error building document symbols for " + uri + ": " + e.getMessage());
        }
        symbols.sort(Comparator.comparingInt((DocumentSymbol s) -> s.getRange().getStart().getLine())
            .thenComparingInt(s -> s.getRange().getStart().getCharacter()));
        return symbols;
    }

    private void collect(OGFile ogFile, String targetFileName, String targetBaseName,
                         String[] lines, List<DocumentSymbol> out, Set<String> seen) {
        // Top-level definitions declared in the file itself
        ogFile.FileNodes.stream().forEach(fileNode -> {
            if (!isFromTargetFile(fileNode.getPos(), targetFileName, targetBaseName) || fileNode.getDefs() == null) {
                return;
            }
            for (TopLevelNode def : fileNode.getDefs()) {
                addTopLevel(def, targetFileName, targetBaseName, lines, out, seen);
            }
        });

        // Top-level functions and tests (anything contained in a type is
        // already covered via TypeWithMembers.members)
        ogFile.Functions.stream().forEach(f -> {
            if (f.getName() == null || enclosingType(f) != null
                    || !isFromTargetFile(f.getPos(), targetFileName, targetBaseName)) {
                return;
            }
            addSymbol(f, SymbolKind.Function, lines, out, seen);
        });
        ogFile.Tests.stream().forEach(t -> {
            if (t.getName() == null || enclosingType(t) != null
                    || !isFromTargetFile(t.getPos(), targetFileName, targetBaseName)) {
                return;
            }
            addSymbol(t, SymbolKind.Function, lines, out, seen);
        });
        // Top-level variables only (block locals have a non-FileNode parent)
        ogFile.VariableDefs.stream().forEach(v -> {
            if (v.getName() == null || !(v.getParent() instanceof FileNode)
                    || !isFromTargetFile(v.getPos(), targetFileName, targetBaseName)) {
                return;
            }
            addSymbol(v, SymbolKind.Variable, lines, out, seen);
        });
    }

    private void addTopLevel(TopLevelNode def, String targetFileName, String targetBaseName,
                             String[] lines, List<DocumentSymbol> out, Set<String> seen) {
        if (def.getName() == null || !isFromTargetFile(def.getPos(), targetFileName, targetBaseName)) {
            return;
        }
        if (def instanceof EnumDef) {
            EnumDef enumDef = (EnumDef) def;
            DocumentSymbol symbol = createSymbol(enumDef, SymbolKind.Enum, lines);
            List<DocumentSymbol> children = new ArrayList<>();
            if (enumDef.getInstances() != null) {
                for (EnumInstance instance : enumDef.getInstances()) {
                    if (instance.getName() != null) {
                        children.add(createSymbol(instance, SymbolKind.EnumMember, lines));
                    }
                }
            }
            symbol.setChildren(children);
            addWithDedupe(symbol, out, seen);
        } else if (def instanceof TypeWithMembers) {
            TypeWithMembers type = (TypeWithMembers) def;
            SymbolKind kind = def instanceof ClassDef ? SymbolKind.Class
                : def instanceof InterfaceDef ? SymbolKind.Interface
                : SymbolKind.Struct;
            DocumentSymbol symbol = createSymbol(type, kind, lines);
            List<DocumentSymbol> children = new ArrayList<>();
            if (type.getMembers() != null) {
                for (TypeMember member : type.getMembers()) {
                    DocumentSymbol child = memberSymbol(member, lines);
                    if (child != null) {
                        children.add(child);
                    }
                }
            }
            symbol.setChildren(children);
            addWithDedupe(symbol, out, seen);
        } else if (def instanceof PropertyDef) {
            addSymbol(def, SymbolKind.Property, lines, out, seen);
        } else if (def instanceof EnumUnionDef) {
            addSymbol(def, SymbolKind.Enum, lines, out, seen);
        }
        // AliasDef and other top-level nodes are skipped
    }

    private DocumentSymbol memberSymbol(TypeMember member, String[] lines) {
        if (member.getName() == null) {
            return null;
        }
        SymbolKind kind;
        if (member instanceof Field) {
            kind = SymbolKind.Field;
        } else if (member instanceof Constructor) {
            kind = SymbolKind.Constructor;
        } else {
            // functions, tests, destructors, global initializers/destructors
            kind = SymbolKind.Method;
        }
        return createSymbol(member, kind, lines);
    }

    private void addSymbol(Node node, SymbolKind kind, String[] lines,
                           List<DocumentSymbol> out, Set<String> seen) {
        if (node instanceof NamedMember) {
            addWithDedupe(createSymbol(node, kind, lines), out, seen);
        }
    }

    private void addWithDedupe(DocumentSymbol symbol, List<DocumentSymbol> out, Set<String> seen) {
        String key = symbol.getRange().getStart().getLine() + ":" + symbol.getName();
        if (seen.add(key)) {
            out.add(symbol);
        }
    }

    private DocumentSymbol createSymbol(Node node, SymbolKind kind, String[] lines) {
        String name = node instanceof NamedMember ? ((NamedMember) node).getName() : null;
        Range fullRange = fullRange(node.getPos(), lines);
        Range selectionRange = selectionRange(node.getPos(), name, lines, fullRange);
        DocumentSymbol symbol = new DocumentSymbol();
        symbol.setName(name);
        symbol.setKind(kind);
        symbol.setRange(fullRange);
        symbol.setSelectionRange(selectionRange);
        return symbol;
    }

    /**
     * Full node range from the AAST position (1-indexed), clamped to the
     * document text.
     */
    private Range fullRange(tyr.tooling.sdk.ast.Position pos, String[] lines) {
        if (pos == null || lines.length == 0) {
            return new Range(new org.eclipse.lsp4j.Position(0, 0), new org.eclipse.lsp4j.Position(0, 0));
        }
        int startLine = clamp((int) pos.getBeginLine() - 1, 0, lines.length - 1);
        int startCol = clamp((int) pos.getBeginColumn() - 1, 0, lineLength(lines, startLine));
        int endLine = clamp((int) pos.getEndLine() - 1, startLine, lines.length - 1);
        int endCol = clamp((int) pos.getEndColumn(), 0, lineLength(lines, endLine));
        if (endLine == startLine && endCol <= startCol) {
            endCol = Math.min(startCol + 1, lineLength(lines, startLine));
        }
        return new Range(new org.eclipse.lsp4j.Position(startLine, startCol),
                         new org.eclipse.lsp4j.Position(endLine, endCol));
    }

    /**
     * Selection range covering only the name, located by searching the source
     * text from the node's begin position (same approach as the semantic
     * tokens region map).
     */
    private Range selectionRange(tyr.tooling.sdk.ast.Position pos, String name,
                                 String[] lines, Range fullRange) {
        if (pos != null && name != null && !name.isEmpty() && lines.length > 0) {
            int startLine = clamp((int) pos.getBeginLine() - 1, 0, lines.length - 1);
            int searchFrom = Math.max(0, (int) pos.getBeginColumn() - 1);
            int foundLine = startLine;
            int foundCol = -1;
            for (int i = 0; i < 5; i++) {
                if (foundLine >= lines.length) {
                    break;
                }
                String line = lines[foundLine];
                if (line != null) {
                    int from = (foundLine == startLine) ? Math.min(searchFrom, line.length()) : 0;
                    foundCol = line.indexOf(name, from);
                    if (foundCol >= 0) {
                        break;
                    }
                }
                foundLine++;
            }
            if (foundCol >= 0) {
                return new Range(new org.eclipse.lsp4j.Position(foundLine, foundCol),
                                 new org.eclipse.lsp4j.Position(foundLine, foundCol + name.length()));
            }
        }
        return new Range(fullRange.getStart(), fullRange.getStart());
    }

    private TypeWithMembers enclosingType(Node node) {
        Node current = node.getParent();
        while (current != null) {
            if (current instanceof TypeWithMembers) {
                return (TypeWithMembers) current;
            }
            current = current.getParent();
        }
        return null;
    }

    private boolean isFromTargetFile(tyr.tooling.sdk.ast.Position pos, String targetFileName, String targetBaseName) {
        if (pos == null || pos.getFile() == null || pos.getFile().getName() == null) {
            return false;
        }
        String astFileName = new File(pos.getFile().getName()).getName();
        String astBaseName = astFileName.endsWith(".tyr")
            ? astFileName.substring(0, astFileName.length() - 4)
            : astFileName;
        return astBaseName.equals(targetBaseName) || astFileName.equals(targetFileName);
    }

    private int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(value, max));
    }

    private int lineLength(String[] lines, int line) {
        if (line < 0 || line >= lines.length || lines[line] == null) {
            return 0;
        }
        return lines[line].length();
    }
}
