package com.example.demo.armazenamento;

import com.example.demo.service.FotoCadastroService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;

import static org.junit.jupiter.api.Assertions.*;

/** Com bokka.arquivos.tipo=r2 o contexto sobe e usa o R2 (valores falsos, sem acesso à rede). */
@SpringBootTest(properties = {"spring.mongodb.uri=mongodb://localhost:27017/tmp_teste_r2_contexto",
        "bokka.arquivos.tipo=r2",
        "bokka.arquivos.r2.endpoint=http://127.0.0.1:9",
        "bokka.arquivos.r2.bucket=bucket-falso",
        "bokka.arquivos.r2.access-key=CHAVE-FALSA",
        "bokka.arquivos.r2.secret-key=SEGREDO-FALSO"})
class ArmazenamentoR2ContextoTest {

    @Autowired
    ApplicationContext contexto;

    @Test
    void contextoSobeComOR2ComoUnicoArmazenamento() {
        assertInstanceOf(ArmazenamentoR2.class, contexto.getBean(ArmazenamentoArquivos.class));
        assertTrue(contexto.getBeansOfType(ArmazenamentoLocal.class).isEmpty());
        assertNotNull(contexto.getBean(FotoCadastroService.class));
    }
}
