package com.NeuroIndex.parser.repositories;

import com.NeuroIndex.entity.models.User;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

@Repository
public interface UserRepo extends JpaRepository<User, Long> {
    @org.springframework.data.jpa.repository.Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    @org.springframework.data.jpa.repository.Query("select u from User u where u.id = :id")
    java.util.Optional<User> lockForGraphUpdate(@org.springframework.data.repository.query.Param("id") Long id);
    User getUserByEmail(String email);
}
