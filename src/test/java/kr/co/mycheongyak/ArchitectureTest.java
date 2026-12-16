package kr.co.mycheongyak;

import jakarta.persistence.Entity;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import kr.co.mycheongyak.common.security.AuthenticatedMember;
import org.junit.jupiter.api.Test;
import org.springframework.data.repository.Repository;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import tools.jackson.databind.JavaType;
import tools.jackson.databind.json.JsonMapper;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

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
    private static final JsonMapper JSON = new JsonMapper();
    private static final Map<String, List<String>> DOMAIN_DEPENDENCIES = Map.of(
            "common", List.of(),
            "housing", List.of(),
            "member", List.of(),
            "eligibility", List.of("member", "housing"),
            "location", List.of("housing"),
            "personalization", List.of("eligibility", "member", "housing", "location"),
            "integration", List.of("housing", "member")
    );
    private static final List<String> MEMBER_MODULES = List.of(
            "account", "answer", "guest", "interest", "notification", "profile"
    );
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
        for (String owner : DOMAIN_DEPENDENCIES.keySet()) {
            if ("common".equals(owner)) {
                continue;
            }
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
    void topLevelDependenciesFollowArchitecture() {
        for (var entry : DOMAIN_DEPENDENCIES.entrySet()) {
            String origin = ROOT + "." + entry.getKey() + "..";
            String[] forbidden = DOMAIN_DEPENDENCIES.keySet().stream()
                    .filter(domain -> !"common".equals(domain))
                    .filter(domain -> !entry.getKey().equals(domain) && !entry.getValue().contains(domain))
                    .map(domain -> ROOT + "." + domain + "..")
                    .toArray(String[]::new);
            noClasses().that().resideInAPackage(origin).should().dependOnClassesThat()
                    .resideInAnyPackage(forbidden).allowEmptyShould(true).check(CLASSES);
        }
    }

    @Test
    void memberModulesExposeOnlyApplication() {
        for (String module : MEMBER_MODULES) {
            String owner = ROOT + ".member." + module;
            noClasses().that().resideInAPackage(ROOT + ".member..").and().resideOutsideOfPackage(owner + "..")
                    .should().dependOnClassesThat()
                    .resideInAnyPackage(owner + "..web..", owner + "..domain..", owner + "..persistence..")
                    .allowEmptyShould(true).check(CLASSES);
        }
    }

    @Test
    void integrationModulesExposeOnlyApplication() {
        String root = ROOT + ".integration.";
        for (var module : CLASSES.stream().map(type -> type.getPackageName())
                .filter(name -> name.startsWith(root))
                .map(name -> name.substring(root.length()).split("\\.")[0]).distinct().toList()) {
            String owner = root + module;
            noClasses().that().resideInAPackage(root + ".").and().resideOutsideOfPackage(owner + "..")
                    .should().dependOnClassesThat()
                    .resideInAnyPackage(owner + "..web..", owner + "..domain..", owner + "..persistence..")
                    .allowEmptyShould(true).check(CLASSES);
        }
    }

    @Test
    void persistenceTypesStayInPersistence() {
        noClasses().that().resideOutsideOfPackage("..persistence..").should()
                .beAnnotatedWith(Entity.class).orShould().beAnnotatedWith(org.springframework.stereotype.Repository.class)
                .orShould().beAssignableTo(Repository.class).check(CLASSES);
    }

    @Test
    void onlySecurityReadsTheSecurityContext() {
        noClasses().that().resideOutsideOfPackage(ROOT + ".common.security..").should().dependOnClassesThat()
                .areAssignableTo(SecurityContextHolder.class).check(CLASSES);
    }

    @Test
    void controllersReadRawQueryThroughApiInput() {
        var rawMethods = Set.of("getParameter", "getParameterValues", "getParameterNames", "getParameterMap", "getQueryString");
        CLASSES.stream().filter(type -> type.getPackageName().contains(".web")
                        && !type.getPackageName().startsWith(ROOT + ".common.web"))
                .flatMap(type -> type.getMethodCallsFromSelf().stream())
                .filter(call -> rawMethods.contains(call.getTarget().getName()))
                .filter(call -> call.getTargetOwner().isAssignableTo(jakarta.servlet.ServletRequest.class))
                .forEach(call -> org.assertj.core.api.Assertions.fail(call.getDescription()));
    }

    @Test
    void controllerUsesSpringSecurityPrincipal() {
        for (var controller : CLASSES) {
            if (!controller.getPackageName().contains(".web")) {
                continue;
            }
            for (var method : controller.getMethods()) {
                if (!method.isAnnotatedWith(RequestMapping.class) && !method.isMetaAnnotatedWith(RequestMapping.class)) {
                    continue;
                }
                for (var parameter : method.getParameters()) {
                    boolean memberPrincipal = parameter.getRawType().isEquivalentTo(AuthenticatedMember.class);
                    assertThat(parameter.isAnnotatedWith(AuthenticationPrincipal.class))
                            .as("인증된 회원 인자 형식: %s", method.getFullName())
                            .isEqualTo(memberPrincipal);
                }
                for (var parameter : method.reflect().getParameters()) {
                    var query = parameter.getAnnotation(RequestParam.class);
                    var path = parameter.getAnnotation(PathVariable.class);
                    var header = parameter.getAnnotation(RequestHeader.class);
                    if (header != null) {
                        assertThat(java.util.stream.Stream.of(header.name(), header.value())
                                .map(String::toLowerCase).toList())
                                .doesNotContain("memberid", "x-member-id");
                    }
                    assertThat(parameter.getName()).as("요청 인자: %s", method.getFullName()).isNotEqualTo("memberId");
                    if (query != null) {
                        assertThat(List.of(query.name(), query.value())).doesNotContain("memberId");
                    }
                    if (path != null) {
                        assertThat(List.of(path.name(), path.value())).doesNotContain("memberId");
                    }
                    if (parameter.isAnnotationPresent(RequestBody.class)) {
                        assertNoMemberIdInput(JSON.constructType(parameter.getParameterizedType()), new HashSet<>());
                    }
                }
            }
        }
    }

    private static void assertNoMemberIdInput(JavaType type, Set<JavaType> seen) {
        if (type == null || !seen.add(type)) {
            return;
        }
        if (type.isContainerType()) {
            assertNoMemberIdInput(type.getContentType(), seen);
            return;
        }
        if (type.isEnumType() || !type.getRawClass().getPackageName().startsWith(ROOT)) {
            return;
        }
        var config = JSON.deserializationConfig();
        var reader = config.classIntrospectorInstance().forOperation(config);
        for (var property : reader.introspectForDeserialization(type, reader.introspectClassAnnotations(type)).findProperties()) {
            if (property.couldDeserialize()) {
                assertThat(property.getName()).as(type.toString()).isNotEqualTo("memberId");
                assertThat(property.findAliases().stream().map(alias -> alias.getSimpleName()))
                        .as(type.toString()).doesNotContain("memberId");
                assertNoMemberIdInput(property.getPrimaryType(), seen);
            }
        }
    }

    @Test
    void topLevelPackagesDoNotFormCycles() {
        slices().matching(ROOT + ".(*)..").should().beFreeOfCycles().check(CLASSES);
    }

    @Test
    void memberAndIntegrationModulesDoNotFormCycles() {
        for (String domain : List.of("member", "integration")) {
            slices().matching(ROOT + "." + domain + ".(*)..").should().beFreeOfCycles().check(CLASSES);
        }
    }
}
