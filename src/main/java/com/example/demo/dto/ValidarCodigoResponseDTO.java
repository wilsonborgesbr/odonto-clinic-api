package com.example.demo.dto;

public record ValidarCodigoResponseDTO(boolean valido, String ticket, String nomeUsuario, String clinicaNome) {

    @Override
    public String toString() {
        return "ValidarCodigoResponseDTO[valido=" + valido + "]";
    }
}
