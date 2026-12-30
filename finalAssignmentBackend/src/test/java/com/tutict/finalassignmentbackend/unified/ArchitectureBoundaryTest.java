package com.tutict.finalassignmentbackend.unified;

import com.sun.source.tree.ImportTree;
import com.sun.source.tree.MemberSelectTree;
import com.sun.source.util.JavacTask;
import com.sun.source.util.TreeScanner;
import org.junit.jupiter.api.Test;
import javax.tools.ToolProvider;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import static org.assertj.core.api.Assertions.assertThat;

/** Uses javac syntax trees, including qualified references and wildcard imports. */
class ArchitectureBoundaryTest {
    @Test void domainAndCommandBoundariesRemainExplicit() throws Exception {
        Path root = Path.of("src/main/java/com/tutict/finalassignmentbackend");
        List<String> violations = new ArrayList<>();
        try (var files = Files.walk(root);
             var manager = ToolProvider.getSystemJavaCompiler().getStandardFileManager(null, null, null)) {
            var sources = manager.getJavaFileObjectsFromPaths(files.filter(p -> p.toString().endsWith(".java")).toList());
            var task = (JavacTask) ToolProvider.getSystemJavaCompiler().getTask(null, manager, null, List.of("-proc:none"), null, sources);
            for (var unit : task.parse()) {
                String file = Path.of(unit.getSourceFile().toUri()).toString().replace('\\', '/');
                new TreeScanner<Void, Void>() {
                    void check(String reference) {
                        boolean domain = file.contains("/appeal/domain/") || file.contains("/payment/domain/");
                        boolean command = file.endsWith("/AppealRecordApplicationService.java") || file.endsWith("/RagDocumentCommands.java");
                        if (domain && reference.startsWith("com.tutict.finalassignmentbackend.controller.")) {
                            violations.add(file + " -> " + reference);
                        }
                        if (command && (reference.contains(".appeal.query.") || reference.contains("SearchRepository"))) {
                            violations.add(file + " -> " + reference);
                        }
                        if (file.endsWith("/AuthWsService.java") && reference.contains("NetWorkHandler")
                                || file.endsWith("/NetWorkHandler.java") && reference.contains("AuthWsService.LoginRequest")
                                || file.endsWith("/AgentRuntime.java") && reference.contains("OllamaAiProvider")) {
                            violations.add(file + " -> " + reference);
                        }
                    }
                    @Override public Void visitImport(ImportTree node, Void unused) {
                        check(node.getQualifiedIdentifier().toString()); return super.visitImport(node, unused);
                    }
                    @Override public Void visitMemberSelect(MemberSelectTree node, Void unused) {
                        check(node.toString()); return super.visitMemberSelect(node, unused);
                    }
                }.scan(unit, null);
            }
        }
        assertThat(violations).isEmpty();
    }
}
