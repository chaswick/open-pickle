package com.w3llspring.fhpb.web.config;

import com.w3llspring.fhpb.web.interceptor.AuthenticatedActivityInterceptor;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

@Configuration
public class AuthenticatedActivityWebConfig implements WebMvcConfigurer {

  private final AuthenticatedActivityInterceptor authenticatedActivityInterceptor;

  public AuthenticatedActivityWebConfig(
      AuthenticatedActivityInterceptor authenticatedActivityInterceptor) {
    this.authenticatedActivityInterceptor = authenticatedActivityInterceptor;
  }

  @Override
  public void addInterceptors(InterceptorRegistry registry) {
    registry.addInterceptor(authenticatedActivityInterceptor);
  }
}
