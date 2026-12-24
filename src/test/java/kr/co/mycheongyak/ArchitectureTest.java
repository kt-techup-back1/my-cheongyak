package kr.co.mycheongyak;

import jakarta.persistence.Entity;
import com.tngtech.archunit.core.domain.Dependency;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.lang.ArchCondition;
import com.tngtech.archunit.lang.ConditionEvents;
import com.tngtech.archunit.lang.SimpleConditionEvent;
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
import java.util.function.BiPredicate;

import static org.assertj.core.api.Assertions.assertThat;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.library.dependencies.SlicesRuleDefinition.slices;

/**
 * 패키지끼리 "누가 누구를 불러도 되는가" 규칙을 자동으로 검사합니다(ArchUnit, DB 없이 실행).
 * <p>문서에만 적어 두면 Controller에서 Repository를 바로 부르는 지름길이 생기기 쉬워, 위반을 테스트 실패로 만듭니다.
 * <p>실패하면 메시지의 "어떤 클래스가 어떤 클래스에 의존"을 보고 Service를 거치도록 호출 경로를 바꿉니다.
 * 규칙을 끄지 않으며, 규칙 자체를 바꾸려면 공통 담당(김한욱)과 먼저 합의합니다.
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
    /** 하위 모듈마다 web·application·persistence를 따로 두는 도메인입니다. 하위 모듈 이름은 실제 패키지에서 읽습니다. */
    private static final Set<String> MODULAR_DOMAINS = Set.of("member", "integration");
    private static final Set<String> INTERNAL_LAYERS = Set.of("web", "domain", "persistence");
    /**
     * 외부 연동 모듈끼리만 함께 쓰는 루트 타입입니다. 수집 모듈에는 application 패키지가 없어 이름으로 하나씩 허용합니다.
     * <p>LH 두 원천과 청약홈이 공유하는 통신·변환·실행 틀과, 수동 수집({@code integration.sync})이 실행하는 Job입니다(#189).
     * 항목을 늘리는 것은 공개 경계를 넓히는 일이므로 공통 담당(김한욱)과 먼저 합의합니다.
     */
    private static final Set<String> INTEGRATION_CONTRACTS = Set.of(
            ROOT + ".integration.cheongyakhome.AnnouncementSyncJob",
            ROOT + ".integration.lh.LhAnnouncementSyncJob",
            ROOT + ".integration.lh.LhClient",
            ROOT + ".integration.lh.LhMapperSupport",
            ROOT + ".integration.lh.SyncJobSupport"
    );
    private static final JavaClasses CLASSES = new ClassFileImporter()
            .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS).importPackages(ROOT);

    /** 업무 로직(application)이 HTTP·웹 기술에 기대지 않는지 확인합니다. 그래야 HTTP 없이 테스트하고 재사용할 수 있습니다. */
    @Test
    void applicationHasNoWebDependency() {
        noClasses().that().resideInAPackage("..application..").should().dependOnClassesThat()
                .resideInAnyPackage("..web..", "jakarta.servlet..", "org.springframework.web..")
                .check(CLASSES);
    }

    /** Controller가 Service를 건너뛰고 DB 코드(persistence)를 직접 쓰지 못하게 합니다. */
    @Test
    void webDoesNotReachIntoPersistence() {
        noClasses().that().resideInAPackage("..web..").should().dependOnClassesThat()
                .resideInAPackage("..persistence..").check(CLASSES);
    }

    /**
     * 다른 도메인은 공개 경계(application)로만 부르게 합니다.
     * <p>금지할 패키지를 나열하면 새 패키지나 도메인 루트의 타입을 놓치므로, 허용할 위치만 정하고 나머지는 모두 막습니다.
     */
    @Test
    void otherDomainsDoNotReachIntoInternalLayers() {
        checkDomainBoundary(CLASSES);
    }

    /** member 하위 모듈끼리는 application으로만 연결되게 합니다. */
    @Test
    void memberModulesExposeOnlyApplication() {
        checkModuleBoundary(CLASSES, "member");
    }

    /** 외부 연동 모듈끼리는 application과 이름으로 허용한 공유 계약으로만 연결되게 합니다. */
    @Test
    void integrationModulesExposeOnlyApplication() {
        checkModuleBoundary(CLASSES, "integration");
    }

    /** {@link ArchitectureBoundaryTest}가 합성 예시로 위 세 테스트와 같은 규칙을 확인할 수 있게 검사 대상을 인자로 받습니다. */
    static void checkPublicBoundary(JavaClasses classes) {
        checkDomainBoundary(classes);
        MODULAR_DOMAINS.forEach(domain -> checkModuleBoundary(classes, domain));
    }

    private static void checkDomainBoundary(JavaClasses classes) {
        classes().that().resideInAPackage(ROOT + "..").should(dependOnlyOnPublicBoundary("다른 도메인",
                (caller, target) -> !domainOf(caller).equals(domainOf(target)))).check(classes);
    }

    private static void checkModuleBoundary(JavaClasses classes, String domain) {
        classes().that().resideInAPackage(ROOT + "." + domain + "..").should(dependOnlyOnPublicBoundary("다른 하위 모듈",
                (caller, target) -> domainOf(target).equals(domain) && !moduleOf(caller).equals(moduleOf(target))))
                .allowEmptyShould(true).check(classes);
    }

    private static ArchCondition<JavaClass> dependOnlyOnPublicBoundary(
            String scope, BiPredicate<JavaClass, JavaClass> crossesBoundary) {
        return new ArchCondition<>(scope + "의 application만 사용") {
            @Override
            public void check(JavaClass caller, ConditionEvents events) {
                for (Dependency dependency : caller.getDirectDependenciesFromSelf()) {
                    JavaClass target = dependency.getTargetClass().getBaseComponentType();
                    if (target.getPackageName().startsWith(ROOT + ".")
                            && crossesBoundary.test(caller, target) && !isPublicTo(caller, target)) {
                        events.add(SimpleConditionEvent.violated(dependency, dependency.getDescription()));
                    }
                }
            }
        };
    }

    private static boolean isPublicTo(JavaClass caller, JavaClass target) {
        List<String> path = packagePath(target);
        String domain = domainOf(target);
        if ("common".equals(domain)) {
            return true;
        }
        if ("integration".equals(domain) && "integration".equals(domainOf(caller))
                && INTEGRATION_CONTRACTS.contains(target.getName().split("\\$")[0])) {
            return true;
        }
        int layer = MODULAR_DOMAINS.contains(domain) ? 2 : 1;
        return path.size() > layer && "application".equals(path.get(layer))
                && path.stream().noneMatch(INTERNAL_LAYERS::contains);
    }

    private static String domainOf(JavaClass type) {
        return packagePath(type).getFirst();
    }

    /** 경계의 단위입니다. 예: {@code housing}, {@code member.profile}. 도메인 루트의 타입은 {@code member}처럼 도메인 자체에 속합니다. */
    private static List<String> moduleOf(JavaClass type) {
        List<String> path = packagePath(type);
        return path.subList(0, Math.min(path.size(), MODULAR_DOMAINS.contains(path.getFirst()) ? 2 : 1));
    }

    /** {@code kr.co.mycheongyak} 아래 패키지 경로입니다. 예: {@code [member, profile, application]}. 루트 자체는 빈 이름 하나입니다. */
    private static List<String> packagePath(JavaClass type) {
        String name = type.getPackageName();
        return name.equals(ROOT) ? List.of("") : List.of(name.substring(ROOT.length() + 1).split("\\."));
    }

    /** DB 코드가 업무 로직·웹 코드를 거꾸로 호출하지 못하게 합니다. */
    @Test
    void persistenceDoesNotDependOnHigherLayers() {
        noClasses().that().resideInAPackage("..persistence..").should().dependOnClassesThat()
                .resideInAnyPackage("..application..", "..web..").check(CLASSES);
    }

    /** 최상위 패키지끼리 아키텍처 문서에서 허용한 방향으로만 호출하는지 확인합니다. */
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

    /** Entity·Repository를 persistence 패키지 밖에 만들지 못하게 합니다. */
    @Test
    void persistenceTypesStayInPersistence() {
        noClasses().that().resideOutsideOfPackage("..persistence..").should()
                .beAnnotatedWith(Entity.class).orShould().beAnnotatedWith(org.springframework.stereotype.Repository.class)
                .orShould().beAssignableTo(Repository.class).check(CLASSES);
    }

    /** 로그인 정보를 보안 코드 밖에서 직접 꺼내지 못하게 합니다. */
    @Test
    void onlySecurityReadsTheSecurityContext() {
        noClasses().that().resideOutsideOfPackage(ROOT + ".common.security..").should().dependOnClassesThat()
                .areAssignableTo(SecurityContextHolder.class).check(CLASSES);
    }

    /** Controller가 쿼리 문자열을 직접 해석해 공통 입력 검사를 건너뛰지 못하게 합니다. */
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

    /** 회원 ID는 로그인 정보에서만 받고 요청 값(memberId)으로 받지 않는지 확인합니다. 남의 ID를 넣는 공격을 막습니다. */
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

    /** 최상위 패키지가 서로를 순환 호출하지 않는지 확인합니다. */
    @Test
    void topLevelPackagesDoNotFormCycles() {
        slices().matching(ROOT + ".(*)..").should().beFreeOfCycles().check(CLASSES);
    }

    /** member·integration 하위 모듈이 서로를 순환 호출하지 않는지 확인합니다. */
    @Test
    void memberAndIntegrationModulesDoNotFormCycles() {
        for (String domain : List.of("member", "integration")) {
            slices().matching(ROOT + "." + domain + ".(*)..").should().beFreeOfCycles().check(CLASSES);
        }
    }
}
