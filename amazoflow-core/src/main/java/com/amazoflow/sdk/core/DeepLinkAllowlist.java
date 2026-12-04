package com.amazoflow.sdk.core;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Deep-link allowlist, shaped like {@code /config.deepLinks}. Lists are copied and unmodifiable. */
public final class DeepLinkAllowlist {

    /** Hosts; a link is allowed when its host equals an entry or is a subdomain. */
    public final List<String> domains;

    /** Custom URL schemes, without {@code ://}. */
    public final List<String> schemes;

    /**
     * Creates an allowlist.
     *
     * @param domains host entries; null means none
     * @param schemes custom schemes; null means none
     */
    public DeepLinkAllowlist(List<String> domains, List<String> schemes) {
        this.domains = copy(domains);
        this.schemes = copy(schemes);
    }

    private static List<String> copy(List<String> in) {
        if (in == null) {
            return Collections.unmodifiableList(new ArrayList<String>());
        }
        return Collections.unmodifiableList(new ArrayList<String>(in));
    }
}
