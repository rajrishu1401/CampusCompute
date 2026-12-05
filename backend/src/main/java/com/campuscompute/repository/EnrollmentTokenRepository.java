package com.campuscompute.repository;

import com.campuscompute.entity.EnrollmentToken;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface EnrollmentTokenRepository extends JpaRepository<EnrollmentToken, Long> {

    Optional<EnrollmentToken> findByToken(String token);

    @Query("SELECT t FROM EnrollmentToken t LEFT JOIN FETCH t.organization LEFT JOIN FETCH t.device WHERE t.token = :token")
    Optional<EnrollmentToken> findByTokenWithDetails(@Param("token") String token);

    List<EnrollmentToken> findByDeviceId(Long deviceId);

    @Modifying
    @Query("DELETE FROM EnrollmentToken t WHERE t.device.id = :deviceId")
    void deleteByDeviceId(@Param("deviceId") Long deviceId);
}
