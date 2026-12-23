package com.example.demo.config;

import com.example.demo.model.Clinica;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.index.IndexInfo;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Índice único de clinicas.codigo na subida: criado quando o banco está limpo; com códigos repetidos, a aplicação
 * segue sem o índice e o log aponta os códigos. Banco temporário próprio; ignorado sem Mongo local.
 */
@SpringBootTest(properties = "spring.mongodb.uri=mongodb://localhost:27017/tmp_teste_indice_clinica")
@EnabledIf("mongoLocalDisponivel")
@ExtendWith(OutputCaptureExtension.class)
class ClinicaIndicesIntegracaoTest {

    static boolean mongoLocalDisponivel() {
        try (java.net.Socket socket = new java.net.Socket()) {
            socket.connect(new java.net.InetSocketAddress("localhost", 27017), 500);
            return true;
        } catch (java.io.IOException e) {
            return false;
        }
    }

    @Autowired MongoTemplate mongo;
    @Autowired ClinicaIndices indices;

    @AfterAll
    static void derrubarBanco(@Autowired MongoTemplate mongo) {
        mongo.getDb().drop();
    }

    @BeforeEach
    void limpar() {
        mongo.dropCollection(Clinica.class);
    }

    private Clinica clinica(String codigo) {
        return mongo.insert(Clinica.builder().codigo(codigo).nome("C " + codigo).ativo(true).build());
    }

    private boolean temIndiceUnico() {
        return mongo.indexOps(Clinica.class).getIndexInfo().stream().filter(IndexInfo::isUnique)
                .anyMatch(i -> i.getIndexFields().get(0).getKey().equals("codigo"));
    }

    @Test
    void bancoSemRepetidos_CriaOIndiceUnicoEERepetivel() {
        clinica("alfa");
        clinica("beta");

        assertTrue(indices.criarIndiceDoCodigo());
        assertTrue(temIndiceUnico());
        assertTrue(indices.criarIndiceDoCodigo(), "rodar de novo não quebra");
        assertThrows(DuplicateKeyException.class, () -> clinica("alfa"), "o índice garante a unicidade");
    }

    @Test
    void codigosRepetidos_NaoDerrubaNaoCriaELogaOsCodigos(CapturedOutput saida) {
        clinica("alfa");
        clinica("alfa");
        clinica("beta");
        clinica("gama");
        clinica("gama");

        assertDoesNotThrow(() -> assertFalse(indices.criarIndiceDoCodigo()));
        assertFalse(temIndiceUnico());
        assertTrue(saida.getAll().contains("Índice único de clinicas.codigo NÃO criado"), saida.getAll());
        assertTrue(saida.getAll().contains("[alfa, gama]"), saida.getAll());

        mongo.remove(org.springframework.data.mongodb.core.query.Query.query(
                org.springframework.data.mongodb.core.query.Criteria.where("nome").is("C alfa")).limit(1), Clinica.class);
        mongo.remove(org.springframework.data.mongodb.core.query.Query.query(
                org.springframework.data.mongodb.core.query.Criteria.where("nome").is("C gama")).limit(1), Clinica.class);
        assertTrue(indices.criarIndiceDoCodigo(), "corrigidos os códigos, a próxima subida cria o índice");
        assertTrue(temIndiceUnico());
    }
}
