package com.example.demo.repository;

import com.example.demo.model.AsaasNotaFiscal;
import org.springframework.data.mongodb.repository.MongoRepository;

import java.util.List;
import java.util.Optional;

public interface AsaasNotaFiscalRepository extends MongoRepository<AsaasNotaFiscal, String> {

    Optional<AsaasNotaFiscal> findByIdAndClinicaId(String id, String clinicaId);

    Optional<AsaasNotaFiscal> findByClinicaIdAndAsaasInvoiceId(String clinicaId, String asaasInvoiceId);

    Optional<AsaasNotaFiscal> findByClinicaIdAndContaReceberIdAndAtivaTrue(String clinicaId, String contaReceberId);

    List<AsaasNotaFiscal> findByClinicaIdAndContaReceberIdOrderByCreatedAtDesc(String clinicaId, String contaReceberId);
}
