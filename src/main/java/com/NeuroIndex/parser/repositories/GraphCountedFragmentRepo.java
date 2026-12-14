package com.NeuroIndex.parser.repositories;

import com.NeuroIndex.parser.persistence.GraphCountedFragment;
import org.springframework.data.jpa.repository.JpaRepository;

public interface GraphCountedFragmentRepo extends JpaRepository<GraphCountedFragment, Long> { }
