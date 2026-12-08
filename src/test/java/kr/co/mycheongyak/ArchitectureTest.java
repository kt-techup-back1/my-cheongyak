package kr.co.mycheongyak;

import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import org.junit.jupiter.api.Test;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.library.dependencies.SlicesRuleDefinition.slices;

/**
 * 패키지 사이의 "누가 누구를 불러도 되는가" 규칙을 자동으로 검사하는 ArchUnit 테스트입니다.
 *
 * <h2>왜 필요한가요?</h2>
 * 규칙을 문서로만 적어 두면, 바쁠 때 Controller에서 Repository를 바로 부르는 지름길이 생기고 곧 모두가 따라 합니다.
 * ArchUnit은 컴파일된 클래스의 import·호출 관계를 읽어 규칙 위반을 테스트 실패로 만듭니다(DB·Spring 없이 수 초 내 실행).
 *
 * <h2>검사하는 규칙</h2>
 * <ol>
 *   <li>application(업무 로직)은 web·서블릿·Spring MVC를 모른다 → 업무 로직을 HTTP 없이 테스트·재사용할 수 있게.</li>
 *   <li>web은 persistence(Entity·Repository)를 직접 쓰지 않고, 다른 도메인은 application 계약을 사용한다
 *       → 예: eligibility가 공고 DB 구조를 직접 읽으면, 공고 테이블 변경 한 번에 자격 기능이 깨진다. 반드시 상대 Service를 통한다.</li>
 *   <li>persistence는 application·web을 호출하지 않는다.</li>
 *   <li>최상위 패키지(common, housing, member, eligibility, integration) 사이에 순환 의존이 없다.</li>
 * </ol>
 * 1차 감사에서 위반 코드 5종을 일부러 넣어 보았고 모두 이 테스트가 실패로 잡아냈습니다.
 *
 * <p>실패했다면: 메시지에 나온 "어떤 클래스가 어떤 클래스에 의존"을 확인하고, 규칙을 끄지 말고 호출 경로를 Service 경유로 바꾸세요.
 * 규칙 자체를 바꿔야 한다면 공통 담당(김한욱)과 먼저 합의합니다.
 */
class ArchitectureTest {
    private static final String ROOT = "kr.co.mycheongyak";
    private static final String[] DOMAINS = {"housing", "member", "eligibility", "integration"};
    private static final com.tngtech.archunit.core.domain.JavaClasses CLASSES = new ClassFileImporter()
            .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS).importPackages(ROOT);

    @Test
    void applicationHasNoWebDependency() {
        noClasses().that().resideInAPackage("..application..").should().dependOnClassesThat()
                .resideInAnyPackage("..web..", "jakarta.servlet..", "org.springframework.web..")
                .check(CLASSES);
    }

    @Test
    void webDoesNotReachIntoPersistence() {
        noClasses().that().resideInAPackage("..web..").should().dependOnClassesThat()
                .resideInAPackage("..persistence..").check(CLASSES);
    }

    @Test
    void otherDomainsDoNotReachIntoInternalLayers() {
        for (String owner : DOMAINS) {
            String ownerPackage = ROOT + "." + owner;
            noClasses().that().resideOutsideOfPackage(ownerPackage + "..").should().dependOnClassesThat()
                    .resideInAnyPackage(ownerPackage + "..web..", ownerPackage + "..domain..",
                            ownerPackage + "..persistence..")
                    .allowEmptyShould(true)
                    .check(CLASSES);
        }
    }

    @Test
    void persistenceDoesNotDependOnHigherLayers() {
        noClasses().that().resideInAPackage("..persistence..").should().dependOnClassesThat()
                .resideInAnyPackage("..application..", "..web..").check(CLASSES);
    }

    @Test
    void topLevelPackagesDoNotFormCycles() {
        slices().matching(ROOT + ".(*)..").should().beFreeOfCycles().check(CLASSES);
    }
}
