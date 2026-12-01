package com.relay.run;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface RunRepository extends JpaRepository<Run, String> {

    /** Read on its own so the engine sees a cancel request without reloading (and un-fencing) the run. */
    @Query("select r.cancelRequested from Run r where r.id = :id")
    boolean isCancelRequested(String id);
}
