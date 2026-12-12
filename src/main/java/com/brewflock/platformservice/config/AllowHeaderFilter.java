package com.brewflock.platformservice.config;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpServletResponseWrapper;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.Arrays;
import java.util.stream.Collectors;

/**
 * The servlet container advertises TRACE in the "Allow" header of OPTIONS responses.
 * TRACE is never served by this application, so it is removed from the advertised methods.
 */
@Component
public class AllowHeaderFilter extends OncePerRequestFilter {

    @Override
    protected void doFilterInternal(HttpServletRequest request,
                                    HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {
        if (!"OPTIONS".equalsIgnoreCase(request.getMethod())) {
            filterChain.doFilter(request, response);
            return;
        }

        filterChain.doFilter(request, new HttpServletResponseWrapper(response) {
            @Override
            public void setHeader(String name, String value) {
                super.setHeader(name, filterAllow(name, value));
            }

            @Override
            public void addHeader(String name, String value) {
                super.addHeader(name, filterAllow(name, value));
            }
        });
    }

    private static String filterAllow(String name, String value) {
        if (!"Allow".equalsIgnoreCase(name) || value == null) {
            return value;
        }
        // Plain split on "," and trim: no regular expression, so no backtracking risk
        return Arrays.stream(value.split(","))
                .map(String::trim)
                .filter(method -> !"TRACE".equalsIgnoreCase(method) && !"TRACK".equalsIgnoreCase(method))
                .collect(Collectors.joining(", "));
    }
}