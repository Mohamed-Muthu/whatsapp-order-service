package com.projecta.orderservice.legal;

import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import com.projecta.orderservice.auth.SecurityConfig;

/** Meta opens this page without any login, so it must stay open. */
@WebMvcTest(PrivacyController.class)
@Import(SecurityConfig.class)
class PrivacyControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @Test
    void privacyPageIsOpenToEveryone() throws Exception {
        mockMvc.perform(get("/privacy"))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.TEXT_HTML))
                .andExpect(content().string(containsString("Privacy policy")))
                .andExpect(content().string(containsString("WhatsApp phone number")));
    }

    @Test
    void otherUnknownPagesStayClosed() throws Exception {
        mockMvc.perform(get("/privacy-not-listed"))
                .andExpect(status().isUnauthorized());
    }
}
