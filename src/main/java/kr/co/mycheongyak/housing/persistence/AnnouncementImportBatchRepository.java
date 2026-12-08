package kr.co.mycheongyak.housing.persistence;

import org.springframework.data.repository.Repository;

/** 수집 실행 증거를 저장합니다. */
public interface AnnouncementImportBatchRepository extends Repository<AnnouncementImportBatch, Long> {
    AnnouncementImportBatch save(AnnouncementImportBatch batch);
}
