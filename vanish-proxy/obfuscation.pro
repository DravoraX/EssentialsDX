-dontshrink
-dontoptimize
-dontusemixedcaseclassnames
-flattenpackagehierarchy com.dravorax.essentialsdx.vanishproxy.internal
-keepattributes Signature,Exceptions,*Annotation*,InnerClasses,EnclosingMethod,Record,NestHost,NestMembers
-renamesourcefileattribute EssentialsDXVanish

# Velocity uses the descriptor class, then Guice and the event bus use annotations.
-keep class com.dravorax.essentialsdx.vanishproxy.VanishProxy {
    @com.google.inject.Inject public <init>(...);
    @com.velocitypowered.api.event.Subscribe public <methods>;
}

# PacketEvents invokes this override through PacketListenerAbstract.
-keepclassmembers class com.dravorax.essentialsdx.vanishproxy.VanishProxy$OutboundPrivacy {
    public void onPacketSend(com.github.retrooper.packetevents.event.PacketSendEvent);
}
