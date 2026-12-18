package com.example.demo.enums;

public enum NomeProcedimentoEnum {
    RESTAURACAO_RESINA("Restauração em Resina", EspecialidadeEnum.CLINICO_GERAL),
    RESTAURACAO_AMALGAMA("Restauração em Amálgama", EspecialidadeEnum.CLINICO_GERAL),
    INLAY("Inlay", EspecialidadeEnum.CLINICO_GERAL),
    ONLAY("Onlay", EspecialidadeEnum.CLINICO_GERAL),
    FACETA_PORCELANA("Faceta de Porcelana", EspecialidadeEnum.ESTETICA),
    FACETA_RESINA("Faceta de Resina", EspecialidadeEnum.ESTETICA),
    TRATAMENTO_CANAL_UNIRRADICULAR("Tratamento de Canal (Uni)", EspecialidadeEnum.ENDODONTIA),
    TRATAMENTO_CANAL_BIRRADICULAR("Tratamento de Canal (Bi)", EspecialidadeEnum.ENDODONTIA),
    TRATAMENTO_CANAL_MULTIRRADICULAR("Tratamento de Canal (Multi)", EspecialidadeEnum.ENDODONTIA),
    RETRATAMENTO_CANAL("Retratamento de Canal", EspecialidadeEnum.ENDODONTIA),
    PROFILAXIA("Profilaxia", EspecialidadeEnum.CLINICO_GERAL),
    RASPAGEM_SUPRAGENGIVAL("Raspagem Supragengival", EspecialidadeEnum.PERIODONTIA),
    RASPAGEM_SUBGENGIVAL("Raspagem Subgengival", EspecialidadeEnum.PERIODONTIA),
    GENGIVECTOMIA("Gengivectomia", EspecialidadeEnum.PERIODONTIA),
    ENXERTO_GENGIVAL("Enxerto Gengival", EspecialidadeEnum.PERIODONTIA),
    EXTRACAO_SIMPLES("Extração Simples", EspecialidadeEnum.CIRURGIA),
    EXTRACAO_DENTE_SISO("Extração de Siso", EspecialidadeEnum.CIRURGIA),
    CIRURGIA_PERIODONTAL("Cirurgia Periodontal", EspecialidadeEnum.PERIODONTIA),
    FRENECTOMIA("Frenectomia", EspecialidadeEnum.CIRURGIA),
    BIOPSIA("Biópsia", EspecialidadeEnum.CIRURGIA),
    INSTALACAO_IMPLANTE("Instalação de Implante", EspecialidadeEnum.IMPLANTODONTIA),
    INSTALACAO_PROTESE_SOBRE_IMPLANTE("Prótese sobre Implante", EspecialidadeEnum.IMPLANTODONTIA),
    ENXERTO_OSSEO("Enxerto Ósseo", EspecialidadeEnum.IMPLANTODONTIA),
    PROTESE_PARCIAL_REMOVIVEL("Prótese Parcial Removível", EspecialidadeEnum.PROTESE),
    PROTESE_TOTAL("Prótese Total", EspecialidadeEnum.PROTESE),
    COROA_PORCELANA("Coroa de Porcelana", EspecialidadeEnum.PROTESE),
    COROA_METALICA("Coroa Metálica", EspecialidadeEnum.PROTESE),
    PONTE_FIXA("Ponte Fixa", EspecialidadeEnum.PROTESE),
    APARELHO_METALICO("Aparelho Metálico", EspecialidadeEnum.ORTODONTIA),
    APARELHO_ESTETICO("Aparelho Estético", EspecialidadeEnum.ORTODONTIA),
    APARELHO_INVISIVEL("Aparelho Invisível", EspecialidadeEnum.ORTODONTIA),
    MANUTENCAO_ORTODONTICA("Manutenção Ortodôntica", EspecialidadeEnum.ORTODONTIA),
    CONTENCAO("Contenção", EspecialidadeEnum.ORTODONTIA),
    SELANTE("Selante", EspecialidadeEnum.ODONTOPEDIATRIA),
    FLUORTERAPIA("Fluorterapia", EspecialidadeEnum.ODONTOPEDIATRIA),
    COROA_PEDIATRICA("Coroa Pediátrica", EspecialidadeEnum.ODONTOPEDIATRIA),
    PULPOTOMIA("Pulpotomia", EspecialidadeEnum.ODONTOPEDIATRIA),
    CLAREAMENTO_CASEIRO("Clareamento Caseiro", EspecialidadeEnum.ESTETICA),
    CLAREAMENTO_CONSULTORIO("Clareamento em Consultório", EspecialidadeEnum.ESTETICA),
    MICROABRASAO("Microabrasão", EspecialidadeEnum.ESTETICA),
    RADIOGRAFIA_PERIAPICAL("Radiografia Periapical", EspecialidadeEnum.RADIOLOGIA),
    RADIOGRAFIA_PANORAMICA("Radiografia Panorâmica", EspecialidadeEnum.RADIOLOGIA),
    TOMOGRAFIA("Tomografia", EspecialidadeEnum.RADIOLOGIA);

    private final String label;
    private final EspecialidadeEnum especialidade;

    NomeProcedimentoEnum(String label, EspecialidadeEnum especialidade) {
        this.label = label;
        this.especialidade = especialidade;
    }

    /** A especialidade fixa do procedimento, usada pelas regras de comissão. */
    public EspecialidadeEnum getEspecialidade() {
        return especialidade;
    }

    public String getLabel() {
        return label;
    }
}
