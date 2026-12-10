package br.com.sysfati.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import java.io.IOException;

/** Cotas de hospedagem aplicadas depois da autenticação e do CSRF. Só existe nos perfis {@code demo} e {@code cloud}. */
interface FiltroCotas {

    void filtrar(HttpServletRequest request, HttpServletResponse response, FilterChain cadeia)
            throws IOException, ServletException;
}
