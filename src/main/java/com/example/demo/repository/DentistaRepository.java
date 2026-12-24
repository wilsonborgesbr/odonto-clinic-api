package com.example.demo.repository;

import com.example.demo.model.Dentista;
import com.example.demo.util.ColacaoPtBr;
import org.springframework.data.mongodb.repository.Query;
import org.springframework.data.mongodb.repository.MongoRepository;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;

import java.util.List;
import java.util.Optional;

public interface DentistaRepository extends MongoRepository<Dentista, String> {

    Optional<Dentista> findByCroAndClinicaId(String cro, String clinicaId);

    Optional<Dentista> findByCpfAndClinicaId(String cpf, String clinicaId);

    List<Dentista> findByClinicaIdAndAtivoTrue(String clinicaId);

    @Query(value = "{ 'clinicaId': ?0, 'ativo': true }", collation = ColacaoPtBr.JSON)
    Page<Dentista> findByClinicaIdAndAtivoTrue(String clinicaId, Pageable pageable);

    /** Sem o campo {@code ativo} também conta: não aparece entre os ativos. */
    @Query(value = "{ 'clinicaId': ?0, 'ativo': { $ne: true } }", collation = ColacaoPtBr.JSON)
    Page<Dentista> findInativosDaClinica(String clinicaId, Pageable pageable);

    Optional<Dentista> findByIdAndClinicaId(String id, String clinicaId);

    boolean existsByIdAndClinicaIdAndAtivoFalse(String id, String clinicaId);

    /** Inativos entre os ids informados: para conferir o acesso de uma lista de usuários numa só consulta. */
    List<Dentista> findByClinicaIdAndIdInAndAtivoFalse(String clinicaId, java.util.Collection<String> ids);

    long countByClinicaIdAndAtivoTrue(String clinicaId);
}
