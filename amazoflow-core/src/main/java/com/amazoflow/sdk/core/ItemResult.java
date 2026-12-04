package com.amazoflow.sdk.core;

/** Result for the item at {@link #index} of a batch. */
public final class ItemResult {
    public final int index;
    public final ItemStatus status;
    /** May be null. */
    public final String code;

    public ItemResult(int index, ItemStatus status, String code) {
        this.index = index;
        this.status = status;
        this.code = code;
    }
}
