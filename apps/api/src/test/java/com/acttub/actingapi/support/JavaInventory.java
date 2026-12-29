package com.acttub.actingapi.support;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;

import javax.tools.Diagnostic;
import javax.tools.JavaFileObject;
import javax.tools.SimpleJavaFileObject;
import javax.tools.StandardJavaFileManager;
import javax.tools.ToolProvider;

import com.sun.source.tree.AnnotationTree;
import com.sun.source.tree.AssignmentTree;
import com.sun.source.tree.ExpressionTree;
import com.sun.source.tree.IdentifierTree;
import com.sun.source.tree.LiteralTree;
import com.sun.source.tree.MemberSelectTree;
import com.sun.source.tree.MethodInvocationTree;
import com.sun.source.tree.NewClassTree;
import com.sun.source.tree.Tree;
import com.sun.source.util.JavacTask;
import com.sun.source.util.TreeScanner;
import com.sun.source.util.Trees;

/** 구조 시험이 함께 쓰는 파일별 목록. 자바 문법 트리는 한 번 읽고 버린다. */
public record JavaInventory(List<String> literals, int nativeQueries, boolean database, boolean entity,
        String table, List<ErrorSite> errors) {

    public record ErrorSite(String status, String detail, boolean body) {
    }

    private static final Map<Path, JavaInventory> MAIN = parse(
            files -> files.getJavaFileObjectsFromPaths(MainSources.javaFiles().values()));

    public static JavaInventory of(Path file) {
        return Objects.requireNonNull(MAIN.get(file.toAbsolutePath()), file.toString());
    }

    public static JavaInventory sample(String source) {
        return parse(files -> List.of(SimpleJavaFileObject.forSource(URI.create("file:///Sample.java"), source))).values()
                .iterator().next();
    }

    private static Map<Path, JavaInventory> parse(
            Function<StandardJavaFileManager, Iterable<? extends JavaFileObject>> sources) {
        var compiler = ToolProvider.getSystemJavaCompiler();
        Map<Path, JavaInventory> result = new HashMap<>();
        try (var files = compiler.getStandardFileManager(null, null, StandardCharsets.UTF_8)) {
            // 이어 쓴 두 문자열도 각각 센다. 테이블 이름만 있는 리터럴을 놓치지 않는다.
            var task = (JavacTask) compiler.getTask(null, files, diagnostic -> {
                if (diagnostic.getKind() == Diagnostic.Kind.ERROR) {
                    throw new AssertionError(diagnostic);
                }
            }, List.of("-proc:none", "-XDallowStringFolding=false"), null, sources.apply(files));
            var positions = Trees.instance(task).getSourcePositions();
            for (var unit : task.parse()) {
                var file = unit.getSourceFile();
                var source = file.getCharContent(false);
                var scanner = new Scanner(tree -> source.subSequence((int) positions.getStartPosition(unit, tree),
                        (int) positions.getEndPosition(unit, tree)).toString());
                scanner.scan(unit, null);
                result.put(Path.of(file.toUri()), scanner.inventory());
            }
            return result;
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
    }

    private static final class Scanner extends TreeScanner<Void, Void> {
        private final Function<Tree, String> spelling;
        private final List<String> literals = new ArrayList<>();
        private final List<ErrorSite> errors = new ArrayList<>();
        private int nativeQueries;
        private boolean database;
        private boolean entity;
        private String table;

        Scanner(Function<Tree, String> spelling) {
            this.spelling = spelling;
        }

        JavaInventory inventory() {
            return new JavaInventory(List.copyOf(literals), nativeQueries, database, entity, table, List.copyOf(errors));
        }

        @Override
        public Void visitLiteral(LiteralTree tree, Void unused) {
            if (tree.getValue() instanceof String) {
                String raw = spelling.apply(tree);
                literals.add(raw.startsWith("\"\"\"") ? raw.substring(raw.indexOf('\n') + 1, raw.length() - 3)
                        : raw.substring(1, raw.length() - 1));
            }
            return null;
        }

        private static String name(Tree tree) {
            return switch (tree) {
                case IdentifierTree id -> id.getName().toString();
                case MemberSelectTree select -> select.getIdentifier().toString();
                default -> "";
            };
        }

        @Override
        public Void visitIdentifier(IdentifierTree tree, Void unused) {
            database |= tree.getName().contentEquals("EntityManager");
            return null;
        }

        @Override
        public Void visitMemberSelect(MemberSelectTree tree, Void unused) {
            database |= tree.getIdentifier().contentEquals("EntityManager");
            return super.visitMemberSelect(tree, unused);
        }

        @Override
        public Void visitAnnotation(AnnotationTree tree, Void unused) {
            String annotation = name(tree.getAnnotationType());
            entity |= annotation.equals("Entity");
            database |= Set.of("Table", "Query", "NativeQuery").contains(annotation);
            if (annotation.equals("NativeQuery")) {
                nativeQueries++;
            }
            for (var argument : tree.getArguments()) {
                if (argument instanceof AssignmentTree pair && pair.getExpression() instanceof LiteralTree value) {
                    String key = pair.getVariable().toString();
                    if (key.equals("nativeQuery") && Boolean.TRUE.equals(value.getValue())) {
                        nativeQueries++;
                    }
                    if (annotation.equals("Table") && key.equals("name") && table == null
                            && value.getValue() instanceof String text) {
                        table = text;
                    }
                }
            }
            return super.visitAnnotation(tree, unused);
        }

        @Override
        public Void visitNewClass(NewClassTree tree, Void unused) {
            if (name(tree.getIdentifier()).equals("ApiException")) {
                error(tree.getArguments(), 0, false);
            }
            return super.visitNewClass(tree, unused);
        }

        @Override
        public Void visitMethodInvocation(MethodInvocationTree tree, Void unused) {
            var method = tree.getMethodSelect();
            String call = name(method);
            if (call.equals("createNativeQuery")) {
                nativeQueries++;
            } else if (call.equals("refuseIf") || call.equals("body")) {
                error(tree.getArguments(), call.equals("refuseIf") ? 1 : 0, call.equals("body"));
            } else if (method instanceof MemberSelectTree select
                    && name(select.getExpression()).equals("ApiException")) {
                error(tree.getArguments(), 0, false);
            }
            return super.visitMethodInvocation(tree, unused);
        }

        private void error(List<? extends ExpressionTree> args, int index, boolean body) {
            if (args.size() > index + 1) {
                String status = args.get(index) instanceof LiteralTree value && value.getValue() instanceof Integer n
                        ? n.toString() : "<동적 상태>";
                String detail = args.get(index + 1) instanceof LiteralTree value && value.getValue() instanceof String text
                        ? text : "<동적>";
                errors.add(new ErrorSite(status, detail, body));
            }
        }
    }
}
