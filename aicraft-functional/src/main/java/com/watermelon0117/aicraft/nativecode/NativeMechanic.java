package com.watermelon0117.aicraft.nativecode;

/** Implemented by compiled item modules. Events execute on the server thread. */
public interface NativeMechanic {
    default boolean replacesVanillaAttack(){return false;}
    default String description(){return "";}
    boolean onEvent(NativeContext context);
}
