package com.kyou.gtnhmelogisticsenhancement.transfer;

import java.util.function.Function;

import appeng.api.storage.data.AEStackTypeRegistry;
import appeng.api.storage.data.IAEStackType;

/** Optional registered types only: no Thaumic Energistics classes are linked on either side. */
public final class TransferStorageTypes {

    private TransferStorageTypes() {}

    public static long batchLimit(final IAEStackType<?> type) {
        return batchLimit(type, AEStackTypeRegistry::getType);
    }

    /** The registry lookup is supplied separately so policy tests do not bootstrap Forge's native stack singletons. */
    static long batchLimit(final IAEStackType<?> type, final Function<String, IAEStackType<?>> registered) {
        if (type == null) {
            return 0;
        }
        final String id = type.getId();
        if (id == null) {
            return 0;
        }
        switch (id) {
            case "item":
            case "fluid":
                // Not a throughput quota: external vanilla container bridges cannot represent larger offers safely.
                return registered.apply(id) == type ? TransferEnergy.MAX_AMOUNT : 0;
            case "essentia":
                // ThE 1.7.68-GTNH: native aspect units, one unit per AE energy operation.
                return registered.apply(id) == type && type.getAmountPerUnit() == 1 ? TransferEnergy.MAX_AMOUNT : 0;
            default:
                return 0;
        }
    }
}
