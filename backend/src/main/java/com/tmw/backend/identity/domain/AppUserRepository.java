package com.tmw.backend.identity.domain;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface AppUserRepository extends JpaRepository<AppUser, UUID> {
    Optional<AppUser> findByUsername(String username);

    @Query("select u.id as id, u.username as username from AppUser u where u.id in :ids")
    List<UsernameView> findUsernames(@Param("ids") Collection<UUID> ids);

    /** Chỉ lấy tên, không kéo theo vai trò của từng người. */
    interface UsernameView {
        UUID getId();

        String getUsername();
    }
}