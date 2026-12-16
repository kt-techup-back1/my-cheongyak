import com.sun.source.tree.AnnotationTree;
import com.sun.source.tree.AssignmentTree;
import com.sun.source.tree.ClassTree;
import com.sun.source.tree.CompilationUnitTree;
import com.sun.source.tree.ExpressionTree;
import com.sun.source.tree.LiteralTree;
import com.sun.source.tree.MethodTree;
import com.sun.source.util.JavacTask;
import com.sun.source.util.TreePathScanner;
import com.sun.source.util.Trees;

import javax.tools.JavaFileObject;
import javax.tools.SimpleJavaFileObject;
import javax.tools.ToolProvider;
import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Git 기준의 활성 테스트 누락과 불완전한 테스트 골격을 거부합니다. */
class VerifyTestScaffolds {
    private static final List<String> ROOTS = List.of("src/test/java", "src/integrationTest/java");
    private static final Set<String> TEST_ANNOTATIONS = Set.of("Test", "ParameterizedTest", "RepeatedTest",
            "TestFactory", "TestTemplate");

    public static void main(String[] args) throws Exception {
        if (args.length < 1 || args.length > 2 || !args[0].matches("[0-9a-f]{40}")) {
            throw new IllegalArgumentException("적용 기준 커밋 SHA가 필요합니다.");
        }
        var status = new ProcessBuilder("git", "status", "--porcelain", "--", ROOTS.getFirst(), ROOTS.getLast())
                .start();
        var changes = status.getInputStream().readAllBytes();
        if (status.waitFor() != 0) {
            throw new IOException("테스트 작업 트리 상태를 확인할 수 없습니다.");
        }
        if (changes.length != 0) {
            System.err.println("경고: 테스트 작업 트리 변경은 HEAD 검사에 포함되지 않습니다.");
        }
        var baseline = inspect(args[0], false);
        var current = inspect("HEAD", true);
        baseline.active().stream().filter(test -> !current.active().contains(test)).sorted().forEach(test ->
                current.errors().add("기존 활성 테스트를 계속 실행해야 합니다: " + test));
        if (!current.errors().isEmpty()) {
            current.errors().forEach(System.err::println);
            System.exit(1);
        }
        if (args.length == 2) {
            Files.write(Path.of(args[1]), current.disabled().stream()
                    .map(test -> test.substring(0, test.indexOf('('))).distinct().sorted().toList());
        }
        System.out.println("JUnit 테스트 골격 검증 통과 (" + current.disabled().size() + " 미구현)");
    }

    private static Report inspect(String ref, boolean inspectContent) throws Exception {
        var arguments = new ArrayList<>(List.of("ls-tree", "-r", "--name-only", ref, "--"));
        arguments.addAll(ROOTS);
        var sources = new ArrayList<Source>();
        for (String path : git(arguments.toArray(String[]::new)).lines().filter(p -> p.endsWith(".java")).toList()) {
            sources.add(new Source(path, git("show", ref + ":" + path)));
        }
        if (sources.isEmpty()) {
            throw new IllegalStateException("검사할 테스트 파일이 없습니다: " + ref);
        }
        var compiler = ToolProvider.getSystemJavaCompiler();
        try (var files = compiler.getStandardFileManager(null, null, StandardCharsets.UTF_8)) {
            var task = (JavacTask) compiler.getTask(null, files, null, List.of("-proc:none"), null, sources);
            var positions = Trees.instance(task).getSourcePositions();
            var report = new Report(new HashSet<>(), new HashSet<>(), new ArrayList<>());
            for (CompilationUnitTree unit : task.parse()) {
                String source = unit.getSourceFile().getCharContent(true).toString();
                new TreePathScanner<Void, String>() {
                    @Override
                    public Void visitClass(ClassTree tree, String container) {
                        String name = container + "." + tree.getSimpleName();
                        if (inspectContent && disabled(tree.getModifiers().getAnnotations()) != null) {
                            report.errors().add("클래스 전체를 비활성화할 수 없습니다: " + name);
                        }
                        if (inspectContent && conditionallyDisabled(tree.getModifiers().getAnnotations())) {
                            report.errors().add("클래스에 조건부 실행을 적용할 수 없습니다: " + name);
                        }
                        return super.visitClass(tree, name);
                    }

                    @Override
                    public Void visitMethod(MethodTree tree, String owner) {
                        var annotations = tree.getModifiers().getAnnotations();
                        if (annotations.stream().noneMatch(annotation -> TEST_ANNOTATIONS.contains(simpleName(annotation)))) {
                            return null;
                        }
                        var id = owner + "#" + tree.getName() + "("
                                + String.join(",", tree.getParameters().stream().map(p -> p.getType().toString()).toList())
                                + ")";
                        if (inspectContent && conditionallyDisabled(annotations)) {
                            report.errors().add("테스트에 조건부 실행을 적용할 수 없습니다: " + id);
                        }
                        AnnotationTree disabled = disabled(annotations);
                        if (disabled == null) {
                            report.active().add(id);
                        } else {
                            report.disabled().add(id);
                            if (inspectContent) {
                                int start = (int) positions.getStartPosition(unit, tree.getBody());
                                int end = (int) positions.getEndPosition(unit, tree.getBody());
                                if (start < 0 || end < start || !validSkeleton(disabled, source.substring(start, end))) {
                                    report.errors().add("이슈·사유·Given/When/Then·fail()이 필요한 테스트: " + id);
                                }
                            }
                        }
                        return null;
                    }
                }.scan(unit, unit.getPackageName() == null ? "" : unit.getPackageName().toString());
            }
            return report;
        }
    }

    private static AnnotationTree disabled(List<? extends AnnotationTree> annotations) {
        return annotations.stream().filter(annotation -> "Disabled".equals(simpleName(annotation)))
                .findFirst().orElse(null);
    }

    private static boolean conditionallyDisabled(List<? extends AnnotationTree> annotations) {
        return annotations.stream().map(VerifyTestScaffolds::simpleName)
                .anyMatch(name -> name.startsWith("Disabled") && !name.equals("Disabled")
                        || name.startsWith("Enabled"));
    }

    private static String simpleName(AnnotationTree annotation) {
        String name = annotation.getAnnotationType().toString();
        return name.substring(name.lastIndexOf('.') + 1);
    }

    private static boolean validSkeleton(AnnotationTree annotation, String source) {
        if (annotation.getArguments().size() != 1) {
            return false;
        }
        ExpressionTree argument = annotation.getArguments().getFirst();
        if (argument instanceof AssignmentTree assignment) {
            argument = assignment.getExpression();
        }
        return argument instanceof LiteralTree literal && literal.getValue() instanceof String reason
                && reason.matches("(?s).*#[1-9][0-9]*\\s+\\S.*")
                && source.contains("// Given:") && source.contains("// When:") && source.contains("// Then:")
                && source.matches("(?s).*\\bfail\\s*\\(.*");
    }

    private static String git(String... args) throws IOException, InterruptedException {
        var command = new ArrayList<>(List.of("git"));
        command.addAll(List.of(args));
        var process = new ProcessBuilder(command).redirectErrorStream(true).start();
        var text = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        if (process.waitFor() != 0) {
            throw new IOException(text);
        }
        return text;
    }

    private record Report(Set<String> active, Set<String> disabled, List<String> errors) {
    }

    private static final class Source extends SimpleJavaFileObject {
        private final String text;

        private Source(String path, String text) {
            super(URI.create("source:///" + path), JavaFileObject.Kind.SOURCE);
            this.text = text;
        }

        @Override
        public CharSequence getCharContent(boolean ignoreEncodingErrors) {
            return text;
        }
    }
}
