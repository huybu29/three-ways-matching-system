package com.tmw.backend.common.security;

@FunctionalInterface
public interface CurrentActorProvider {
    String getCurrentActor();
}