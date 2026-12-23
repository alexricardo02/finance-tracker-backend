package com.example.config;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpStatus;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.HttpStatusEntryPoint;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;

import com.example.security.DependencyOutageFilter;
import com.example.security.IdempotencyFilter;
import com.example.security.JwtRequestFilter;
import com.example.security.RateLimitFilter;

@Configuration
@EnableWebSecurity
@EnableMethodSecurity
public class SecurityConfig {
	
	@Autowired
	private RateLimitFilter rateLimitFilter;
	
	@Autowired
	private IdempotencyFilter idempotencyFilter;

    @Autowired
    private JwtRequestFilter jwtRequestFilter;

    @Autowired
    private DependencyOutageFilter dependencyOutageFilter;

    @Bean
    public SecurityFilterChain filterChain(HttpSecurity http) throws Exception {
        http
        .csrf(csrf -> csrf.disable())
        .cors(Customizer.withDefaults())
        .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
        .exceptionHandling(exceptions -> exceptions
            .authenticationEntryPoint(new HttpStatusEntryPoint(HttpStatus.UNAUTHORIZED))
            // The default handler goes through /error, where the user is anonymous again and gets a 401
            .accessDeniedHandler((request, response, denied) -> response.setStatus(HttpStatus.FORBIDDEN.value())))
        .authorizeHttpRequests(auth -> auth
            .requestMatchers(
                "/api/users/login", "/api/users/login/",
                "/api/users/register", "/api/users/register/",
                "/api/users/refresh", "/api/users/refresh/",
                "/api/users/logout", "/api/users/logout/",
                "/api/users/forgot-password", "/api/users/forgot-password/",
                "/api/users/reset-password", "/api/users/reset-password/"
            ).permitAll()
            // Only reachable when SPRINGDOC_ENABLED turns the documentation on
            .requestMatchers("/v3/api-docs/**", "/swagger-ui/**", "/swagger-ui.html").permitAll()
            .requestMatchers("/actuator/health", "/actuator/health/**").permitAll()
            .requestMatchers("/actuator/**").hasRole("ADMIN")
            .requestMatchers("/api/incomes/**", "/api/expenses/**").authenticated()
            .requestMatchers("/api/settings/**").authenticated()
            .anyRequest().authenticated()
        );

        http.addFilterBefore(jwtRequestFilter, UsernamePasswordAuthenticationFilter.class);
        // After the CORS filter and before every filter that needs Redis or the database.
        http.addFilterBefore(dependencyOutageFilter, JwtRequestFilter.class);
        http.addFilterAfter(rateLimitFilter, JwtRequestFilter.class);
        // Must run after JwtRequestFilter: stored responses are looked up by the authenticated user.
        http.addFilterAfter(idempotencyFilter, RateLimitFilter.class);

        return http.build();
    }

    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }
}