package pe.edu.pucp.tesis.spazia.devices.internal;

import com.tngtech.archunit.base.DescribedPredicate;
import com.tngtech.archunit.core.domain.JavaCall;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.lang.syntax.ArchRuleDefinition;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** RNF-12 y 03 L2125: el núcleo no crea things, no adjunta políticas ni principales y no borra certificados. */
class IotLeastPrivilegeTest {

    private static final String FORBIDDEN = "(?i)(create|delete|attach|detach).*(thing|policy|certificate|principal|keys).*";

    @Test
    @DisplayName("RNF-12: ninguna clase del núcleo llama a CreateThing, AttachPolicy ni DeleteCertificate del SDK de IoT")
    void noForbiddenIotCalls() {
        var classes = new ClassFileImporter().withImportOption(new ImportOption.DoNotIncludeTests())
                .importPackages("pe.edu.pucp.tesis.spazia");
        DescribedPredicate<JavaCall<?>> forbidden = DescribedPredicate.describe("operación de IoT que crea, adjunta o borra",
                call -> call.getTargetOwner().getPackageName().startsWith("software.amazon.awssdk.services.iot")
                        && call.getTarget().getName().matches(FORBIDDEN));
        ArchRuleDefinition.noClasses().should().callMethodWhere(forbidden)
                .because("el rol del núcleo no tiene esos permisos de IoT").check(classes);
    }
}
