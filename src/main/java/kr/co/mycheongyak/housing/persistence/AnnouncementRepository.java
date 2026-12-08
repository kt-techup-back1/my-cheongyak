package kr.co.mycheongyak.housing.persistence;

import org.springframework.data.repository.Repository;

import java.util.Optional;

public interface AnnouncementRepository extends Repository<Announcement, Long> {
    Optional<Announcement> findById(long id);
}
