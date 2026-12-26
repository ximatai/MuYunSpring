package net.ximatai.muyun.spring.platform.web;

import net.ximatai.muyun.spring.ability.PlatformAbilityRuntime;
import net.ximatai.muyun.spring.ability.reference.ReferenceAbility;
import net.ximatai.muyun.spring.ability.reference.ReferenceReadPipeline;
import net.ximatai.muyun.spring.ability.reference.ReferenceTarget;
import net.ximatai.muyun.spring.common.exception.PlatformException;

import java.util.List;
import java.util.Map;
import java.util.function.BiConsumer;
import java.util.function.Function;

/** Batches page-only dotted projections through the normal reference read contract. */
public final class PageReferenceProjectionReader {
    private PageReferenceProjectionReader() {
    }

    public static <T> void populate(ReferenceTarget rootTarget, List<T> records, List<String> fields,
                                    Function<T, Map<String, Object>> values,
                                    BiConsumer<T, Map<String, Object>> output) {
        if (records == null || records.isEmpty() || fields == null || fields.stream().noneMatch(field -> field.contains("."))) {
            return;
        }
        List<PageReferencePath> paths = fields.stream().filter(field -> field != null && field.contains("."))
                .distinct().map(field -> PageReferencePathCompiler.compile(rootTarget, field)).toList();
        var plans = paths.stream().map(path -> PageReferencePathCompiler.plan(rootTarget, path.loadPath().sourceField()))
                .distinct().toList();
        new ReferenceReadPipeline<>(plans, paths.stream().map(PageReferencePath::loadPath).toList(), values, output,
                PageReferenceProjectionReader::ability, PlatformAbilityRuntime.referenceReadObserver()).populatePaths(records);
    }

    private static ReferenceAbility<?> ability(ReferenceTarget target) {
        return PlatformAbilityRuntime.referenceTargetResolver().resolve(target).orElseThrow(() ->
                new PlatformException("reference target is not registered: " + target.qualifiedName()));
    }
}
