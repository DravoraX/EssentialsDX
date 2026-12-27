# EssentialsDX :: private, optional bytecode obfuscation
# Renaming is a deterrent, not encryption or a change to licensing terms.
# No PINs, hidden unlocks, AI instructions, network callbacks or runtime guards.
# Only plugin-owned bytecode is input; dependencies are shaded unchanged afterward.

# Avoid changing game behavior or deleting reflection-discovered code.
-dontshrink
-dontoptimize
-dontusemixedcaseclassnames
# Remove meaningful internal package boundaries as well as class/member names.
# Kept public APIs/entry points retain their original binary names.
-flattenpackagehierarchy com.dravorax.essentialsdx.internal
-adaptclassstrings com.dravorax.essentialsdx.**
-keepattributes Signature,Exceptions,*Annotation*,InnerClasses,EnclosingMethod,Record,NestHost,NestMembers,PermittedSubclasses,LineNumberTable,SourceFile
-renamesourcefileattribute EssentialsDX

# Bukkit loads this name from plugin.yml. Keep public lifecycle/helper methods.
-keep class com.dravorax.essentialsdx.EssentialsDxPlugin {
    public <init>();
    public *;
}
-keep class com.dravorax.essentialsdx.regional.RegionalEssentialsDxPlugin { public *; }
# Called by MultiRegionDX through its public interfaces, not Bukkit annotations.
-keepclassmembers class com.dravorax.essentialsdx.regional.** { public *; }

# Public extension contracts (including nested records and returned region API).
-keep class com.dravorax.essentialsdx.api.** { *; }
-keep interface com.dravorax.essentialsdx.api.** { *; }
-keep interface com.dravorax.essentialsdx.region.RegionProvider { *; }
-keep class com.dravorax.essentialsdx.region.RegionProviderRegistry { *; }

# Explicit plugin-owned reflection; method parameter class literals are adapted.
-keep class com.dravorax.essentialsdx.integration.vault.VaultBridge {
    public static *** connect(...);
}
-keepclassmembers class com.dravorax.essentialsdx.** {
    @org.bukkit.event.EventHandler <methods>;
}

# These names are part of saved SQL/YAML/configuration, not implementation detail.
-keep enum com.dravorax.essentialsdx.** { *; }

# Optional provider subclasses must retain their externally called overrides.
-keepclassmembers class com.dravorax.essentialsdx.integration.** {
    public *;
    protected *;
}
