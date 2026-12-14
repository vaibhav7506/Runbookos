package com.vaibhav.runbookos.modules.incident.domain;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Slice;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface IncidentRepository extends JpaRepository<Incident, UUID> {
  long countByOrganizationIdAndStatusNotIn(
      UUID organizationId, java.util.Collection<IncidentStatus> statuses);

  Optional<Incident> findByIdAndOrganizationId(UUID id, UUID organizationId);

  Optional<Incident>
      findFirstByOrganizationIdAndFingerprintAndStatusNotInAndLastSignalAtAfterOrderByLastSignalAtDesc(
          UUID org,
          String fingerprint,
          java.util.Collection<IncidentStatus> excluded,
          Instant after);

  @Query(
      """
      select i from Incident i where i.organizationId=:org
      and (:status is null or i.status=:status) and (:severity is null or i.severity=:severity)
      and (:service is null or i.affectedService=:service)
      and (cast(:cursor as timestamp) is null or i.lastSignalAt < :cursor)
      and (:query = '' or lower(i.title) like concat('%',lower(:query),'%') or lower(i.affectedService) like concat('%',lower(:query),'%'))
      order by i.lastSignalAt desc, i.id desc
      """)
  Slice<Incident> search(
      @Param("org") UUID org,
      @Param("status") IncidentStatus status,
      @Param("severity") IncidentSeverity severity,
      @Param("service") String service,
      @Param("query") String query,
      @Param("cursor") Instant cursor,
      Pageable pageable);
}
