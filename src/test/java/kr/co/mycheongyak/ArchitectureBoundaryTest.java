package kr.co.mycheongyak;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import javax.tools.ToolProvider;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * {@link ArchitectureTest#checkPublicBoundary}가 위반만 잡고 정상 의존은 통과시키는지 합성 클래스로 확인합니다.
 * <p>제품 코드에는 위반이 없어서, 제품 코드만 검사하면 규칙이 아무것도 못 잡는 상태가 되어도 테스트가 통과합니다.
 * 그래서 "부르는 클래스 → 불리는 클래스" 한 쌍을 임시 폴더에 컴파일해 같은 규칙에 넣습니다. 제품 코드와 빌드 결과에는 남지 않습니다.
 * <p>표의 이름은 {@code kr.co.mycheongyak} 아래 경로입니다. 실제로 없는 모듈({@code newmodule})은 새 패키지가 추가된 상황입니다.
 */
class ArchitectureBoundaryTest {
    private static final String ROOT = "kr.co.mycheongyak.";

    @TempDir
    private Path directory;

    /**
     * Given 공개 경계 밖의 공개 타입을 다른 도메인·모듈이 참조할 때, When 규칙을 검사하면, Then 그 타입 이름과 함께 실패합니다.
     * <p>여기서 실패하면 규칙이 느슨해져 해당 위치의 참조를 놓치고 있다는 뜻입니다.
     */
    @ParameterizedTest(name = "{0} → {1}")
    @CsvSource({
            // 금지 목록에 없던 새 패키지와 도메인 루트
            "eligibility.application.Caller, housing.support.Helper",
            "eligibility.application.Caller, housing.RootType",
            "personalization.application.Caller, member.profile.support.Helper",
            "personalization.application.Caller, member.profile.RootType",
            "personalization.application.Caller, member.RootType",
            "housing.application.Caller, newdomain.support.Helper",
            // 목록에 등록하지 않은 새 하위 모듈
            "member.account.application.Caller, member.newmodule.persistence.Store",
            "member.account.application.Caller, member.newmodule.support.Helper",
            "member.account.application.Caller, member.newmodule.RootType",
            "member.account.application.Caller, member.RootType",
            "integration.sync.application.Caller, integration.newmodule.persistence.Store",
            "integration.sync.application.Caller, integration.newmodule.support.Helper",
            "integration.sync.application.Caller, integration.newmodule.RootType",
            // 공유 계약으로 정하지 않은 연동 모듈의 루트 타입, 연동 밖에서 부르는 공유 계약
            "integration.cheongyakhome.Caller, integration.lh.LhMapper",
            "personalization.application.Caller, integration.lh.LhMapperSupport",
            // 기존 규칙이 막던 내부 계층
            "eligibility.application.Caller, housing.web.Controller",
            "eligibility.application.Caller, housing.domain.Model",
            "eligibility.application.Caller, housing.persistence.Store",
            "eligibility.application.Caller, housing.application.persistence.Store",
            "member.account.application.Caller, member.profile.persistence.Store",
            "member.RootCaller, member.profile.persistence.Store",
            "integration.lh.Caller, integration.sync.persistence.Store"
    })
    void rejectsReferenceOutsidePublicBoundary(String caller, String target) throws IOException {
        JavaClasses classes = compile(caller, target);

        assertThatThrownBy(() -> ArchitectureTest.checkPublicBoundary(classes))
                .isInstanceOf(AssertionError.class)
                .hasMessageContaining(ROOT + caller)
                .hasMessageContaining(ROOT + target);
    }

    /**
     * Given 문서가 허용한 의존일 때, When 같은 규칙을 검사하면, Then 통과합니다.
     * <p>여기서 실패하면 규칙이 지나치게 엄격해져 정상 코드를 막고 있다는 뜻입니다.
     */
    @ParameterizedTest(name = "{0} → {1}")
    @CsvSource({
            "eligibility.application.Caller, housing.application.Service",
            "eligibility.application.Caller, housing.application.model.Result",
            "personalization.application.Caller, member.profile.application.Service",
            "member.account.application.Caller, member.newmodule.application.Service",
            "integration.lh.Caller, integration.newmodule.application.Service",
            "integration.cheongyakhome.Caller, integration.lh.LhMapperSupport",
            "housing.application.Caller, common.support.Helper",
            "housing.application.Caller, housing.support.Helper",
            "member.profile.application.Caller, member.profile.persistence.Store"
    })
    void acceptsReferenceInsidePublicBoundary(String caller, String target) throws IOException {
        JavaClasses classes = compile(caller, target);

        assertThatCode(() -> ArchitectureTest.checkPublicBoundary(classes)).doesNotThrowAnyException();
    }

    /** {@code target}을 필드로 참조하는 {@code caller}를 컴파일해 두 클래스만 읽어 옵니다. */
    private JavaClasses compile(String caller, String target) throws IOException {
        Path targetSource = write(target, "");
        Path callerSource = write(caller, ROOT + target + " dependency;");
        int result = ToolProvider.getSystemJavaCompiler().run(null, null, null,
                "-proc:none", "-classpath", directory.toString(), "-d", directory.toString(),
                targetSource.toString(), callerSource.toString());
        assertThat(result).as("합성 클래스 컴파일").isZero();

        JavaClasses classes = new ClassFileImporter().importPath(directory);
        assertThat(classes).as("합성 클래스 한 쌍").hasSize(2);
        return classes;
    }

    private Path write(String type, String body) throws IOException {
        String name = ROOT + type;
        int separator = name.lastIndexOf('.');
        String simpleName = name.substring(separator + 1);
        Path source = directory.resolve(simpleName + ".java");
        return Files.writeString(source, "package %s; public class %s { %s }"
                .formatted(name.substring(0, separator), simpleName, body));
    }
}
