package br.com.discstrike.player.infrastructure;

import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;

interface PlayerJpaRepository extends Repository<PlayerEntity, UUID> {

    Optional<PlayerEntity> findById(UUID id);

    List<PlayerEntity> findByIdIn(Set<UUID> ids);

    Optional<PlayerEntity> findByOidcIssuerAndOidcSubject(String oidcIssuer, String oidcSubject);

    @Modifying
    @Query(nativeQuery = true, value = """
            insert into player (id, oidc_issuer, oidc_subject, display_name)
            values (:id, :issuer, :subject, :displayName)
            on conflict (oidc_issuer, oidc_subject) do nothing""")
    void insertIfAbsent(UUID id, String issuer, String subject, String displayName);

    @Modifying(clearAutomatically = true)
    @Query("update PlayerEntity p set p.displayName = :displayName, p.updatedAt = instant where p.id = :id")
    void updateDisplayName(UUID id, String displayName);
}
