package br.edu.iftm.uberhub_mentorias_profile_service.config;

import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;

@Configuration
@EnableWebSecurity
public class SecurityConfig {

    private final JwtAuthFilter jwtAuthFilter;
    private final boolean enforceJwt;

    public SecurityConfig(
            JwtAuthFilter jwtAuthFilter,
            @Value("${security.jwt.enforce:false}") boolean enforceJwt) {
        this.jwtAuthFilter = jwtAuthFilter;
        this.enforceJwt = enforceJwt;
    }

    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http) throws Exception {
        http
                .csrf(csrf -> csrf.disable())
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .exceptionHandling(ex -> ex
                        .authenticationEntryPoint((request, response, authException) ->
                                response.setStatus(HttpServletResponse.SC_UNAUTHORIZED))
                        .accessDeniedHandler((request, response, accessDeniedException) ->
                                response.setStatus(HttpServletResponse.SC_FORBIDDEN))
                )
                .authorizeHttpRequests(auth -> {
                    auth.requestMatchers(
                            "/actuator/**",
                            "/profiles/health",
                            "/api/v1/profiles/health",
                            "/api/profile/**"
                    ).permitAll();
                    auth.requestMatchers(HttpMethod.GET, "/tags", "/api/v1/tags").permitAll();

                    if (enforceJwt) {
                        auth.requestMatchers(HttpMethod.POST, "/tags", "/api/v1/tags").hasRole("ADMIN");
                        auth.requestMatchers(HttpMethod.PUT, "/tags/**", "/api/v1/tags/**").hasRole("ADMIN");
                        auth.requestMatchers(HttpMethod.DELETE, "/tags/**", "/api/v1/tags/**").hasRole("ADMIN");
                        auth.requestMatchers(HttpMethod.GET, "/profiles/mentors/pending", "/api/v1/profiles/mentors/pending")
                                .hasRole("ADMIN");
                        auth.requestMatchers(HttpMethod.PUT, "/profiles/mentor/*/status", "/api/v1/profiles/mentor/*/status")
                                .hasRole("ADMIN");
                        auth.requestMatchers(HttpMethod.POST, "/profiles/mentor", "/api/v1/profiles/mentor")
                                .hasAnyRole("MENTEE", "MENTOR", "ADMIN");
                        auth.requestMatchers(HttpMethod.PUT, "/profiles/mentor", "/api/v1/profiles/mentor")
                                .hasAnyRole("MENTOR", "ADMIN");
                        auth.anyRequest().authenticated();
                    } else {
                        auth.requestMatchers(
                                "/profiles/**",
                                "/api/v1/profiles/**",
                                "/tags/**",
                                "/api/v1/tags/**"
                        ).permitAll();
                        auth.anyRequest().authenticated();
                    }
                })
                .addFilterBefore(jwtAuthFilter, UsernamePasswordAuthenticationFilter.class);

        return http.build();
    }
}
