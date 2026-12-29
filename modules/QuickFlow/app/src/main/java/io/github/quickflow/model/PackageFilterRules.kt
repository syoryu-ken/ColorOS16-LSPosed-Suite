package io.github.quickflow.model

/**
 * Package rule matcher for Pillar 3: FLAG_SECURE screenshot/recording bypass.
 */
object PackageFilterRules {

    /**
     * Parses package names separated by newlines, commas, semicolons, or whitespace.
     * Supports `#` comments and trims whitespace cleanly.
     */
    fun parsePackageSet(rawRules: String?): Set<String> {
        if (rawRules.isNullOrBlank()) return emptySet()
        val result = LinkedHashSet<String>()
        for (line in rawRules.lines()) {
            val uncommented = line.substringBefore('#').trim()
            if (uncommented.isEmpty()) continue
            val tokens = uncommented.split(',', '，', ';', '；', ' ', '\t')
            for (token in tokens) {
                val pkg = token.trim()
                if (pkg.isNotEmpty() && isPlausiblePackageToken(pkg)) {
                    result.add(pkg)
                }
            }
        }
        return result
    }

    private fun isPlausiblePackageToken(token: String): Boolean {
        // Allow standard Android package names or wildcard prefix like "com.bank.*"
        return token.all { it.isLetterOrDigit() || it == '.' || it == '_' || it == '-' || it == '*' }
    }

    fun matchesPackage(packageName: String?, rules: Set<String>): Boolean {
        if (packageName.isNullOrBlank() || rules.isEmpty()) return false
        if (rules.contains(packageName)) return true
        for (rule in rules) {
            if (rule.endsWith("*")) {
                val prefix = rule.dropLast(1)
                if (prefix.isNotEmpty() && packageName.startsWith(prefix)) {
                    return true
                }
            }
        }
        return false
    }

    fun shouldBypassFlagSecure(
        masterEnabled: Boolean,
        bypassEnabled: Boolean,
        mode: FlagSecureMode,
        packageName: String?,
        rawRules: String?
    ): Boolean {
        if (!masterEnabled || !bypassEnabled) return false
        return when (mode) {
            FlagSecureMode.GLOBAL -> true
            FlagSecureMode.WHITELIST -> matchesPackage(packageName, parsePackageSet(rawRules))
            FlagSecureMode.BLACKLIST -> !matchesPackage(packageName, parsePackageSet(rawRules))
        }
    }

    fun shouldBypassFlagSecure(
        masterEnabled: Boolean,
        bypassEnabled: Boolean,
        mode: FlagSecureMode,
        packageName: String?,
        parsedRules: Set<String>
    ): Boolean {
        if (!masterEnabled || !bypassEnabled) return false
        return when (mode) {
            FlagSecureMode.GLOBAL -> true
            FlagSecureMode.WHITELIST -> matchesPackage(packageName, parsedRules)
            FlagSecureMode.BLACKLIST -> !matchesPackage(packageName, parsedRules)
        }
    }
}
