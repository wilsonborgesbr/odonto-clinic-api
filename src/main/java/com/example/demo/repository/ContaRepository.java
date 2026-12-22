package com.example.demo.repository;

import com.example.demo.model.Conta;
import org.springframework.data.mongodb.repository.MongoRepository;
import org.springframework.stereotype.Repository;

import java.util.Optional;

@Repository
public interface ContaRepository extends MongoRepository<Conta, String> {

    /** E-mail já normalizado ({@code FormatadorTexto.email}). */
    Optional<Conta> findByEmail(String email);

    boolean existsByEmail(String email);
}
