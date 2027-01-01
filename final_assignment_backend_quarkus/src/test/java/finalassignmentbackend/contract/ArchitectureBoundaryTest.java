package finalassignmentbackend.contract;

import com.sun.source.util.JavacTask;
import javax.tools.ToolProvider;
import java.nio.file.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/** Compiler-parsed imports protect concrete ownership decisions in ADR-008. */
class ArchitectureBoundaryTest {
    @Test void servicesDoNotDependOnControllersOrWebSocketTransport() throws Exception {
        var compiler=ToolProvider.getSystemJavaCompiler();assertNotNull(compiler);
        try(var files=Files.walk(Path.of("src/main/java/finalassignmentbackend/service"));var manager=compiler.getStandardFileManager(null,null,null)) {
            var sources=manager.getJavaFileObjectsFromPaths(files.filter(p->p.toString().endsWith(".java")).toList());
            var task=(JavacTask)compiler.getTask(null,manager,null,List.of("-proc:none"),null,sources);
            for(var unit:task.parse())for(var imported:unit.getImports()) {
                String name=imported.getQualifiedIdentifier().toString();
                assertFalse(name.startsWith("finalassignmentbackend.controller.") || name.equals("finalassignmentbackend.config.NetWorkHandler"),unit.getSourceFile()+": "+name);
            }
        }
    }
    @Test void workflowAdapterDelegatesAppealAndPaymentDecisions() throws Exception {
        String source=Files.readString(Path.of("src/main/java/finalassignmentbackend/controller/WorkflowController.java"));
        assertFalse(source.contains("stateMachineService.processAppealState"));assertFalse(source.contains("stateMachineService.processPaymentState"));
        assertTrue(source.contains("appealManagementService.processEvent"));assertTrue(source.contains("paymentRecordService.processEvent"));
    }
}
