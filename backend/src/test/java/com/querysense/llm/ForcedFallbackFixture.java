package com.querysense.llm;

import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;

@TestConfiguration(proxyBeanMethods = false)
public class ForcedFallbackFixture {
    @Bean
    static BeanPostProcessor forcePrimaryRateLimitForLiveFallback() {
        return new BeanPostProcessor() {
            @Override
            public Object postProcessAfterInitialization(Object bean, String beanName) {
                if ("openrouter".equals(System.getProperty("dialogue.live")) && "geminiLlmProvider".equals(beanName)) {
                    return new LlmProvider() {
                        @Override
                        public String name() {
                            return "gemini";
                        }

                        @Override
                        public LlmResult<String> complete(LlmRequest.Template template, String instructions,
                                                          String userInput, boolean structured) {
                            throw new LlmException(LlmException.Reason.RATE_LIMITED);
                        }
                    };
                }
                return bean;
            }
        };
    }
}
