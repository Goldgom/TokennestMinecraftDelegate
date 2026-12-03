package top.goldgom.aibotassist.api;

import net.minecraft.resources.ResourceLocation;
import top.goldgom.aibotassist.ExecutorStock;

/** Register one namespaced server-side adapter at mod setup. External adapters run before bundled adapters,
 * then the loader's sided inventory API. Return null to decline, INACCESSIBLE to deny fallback.
 * A source identity must represent its underlying warehouse across ports. Queries must never mutate storage.
 * Extract only ordinary matching items and return the actual count; insertion must preserve components. */
public final class ExecutorStorageApi {
    public static void register(ResourceLocation id, ExecutorStock.NetworkAdapter adapter) {
        ExecutorStock.register(id, adapter);
    }
    private ExecutorStorageApi() {}
}
