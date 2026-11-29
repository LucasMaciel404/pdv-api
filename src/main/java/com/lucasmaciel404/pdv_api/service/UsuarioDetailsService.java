package com.lucasmaciel404.pdv_api.service;

import com.lucasmaciel404.pdv_api.model.UserModel;
import com.lucasmaciel404.pdv_api.repository.UserRepository;
import com.lucasmaciel404.pdv_api.security.AuthenticatedUserDetails;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class UsuarioDetailsService implements UserDetailsService {

    private final UserRepository userRepository;

    @Override
    public UserDetails loadUserByUsername(String username) throws UsernameNotFoundException {

        UserModel user = userRepository.findByEmail(username).orElseThrow(()-> new UsernameNotFoundException(username));
        UserDetails base = User.builder()
                .username(user.getEmail())
                .password(user.getPassword())
                .roles("USER")
                // Usuário inativo não autentica: o filtro JWT responde 403 USER_INACTIVE.
                .disabled(!Boolean.TRUE.equals(user.getActive()))
                .build();

        // Leva a última troca de senha (V14): o filtro JWT recusa tokens anteriores a ela.
        return new AuthenticatedUserDetails(
                base.getUsername(),
                base.getPassword(),
                base.isEnabled(),
                base.getAuthorities(),
                user.getPasswordChangedAt()
        );
    }
}
