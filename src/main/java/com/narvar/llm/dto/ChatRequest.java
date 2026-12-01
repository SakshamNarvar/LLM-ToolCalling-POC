package com.narvar.llm.dto;

import lombok.Getter;
import lombok.RequiredArgsConstructor;
import lombok.Setter;

@Setter
@Getter
@RequiredArgsConstructor
public class ChatRequest {
    private String conversationId;
    private String question;

}
