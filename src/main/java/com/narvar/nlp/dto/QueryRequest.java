package com.narvar.nlp.dto;

import lombok.Getter;
import lombok.RequiredArgsConstructor;
import lombok.Setter;

@Getter
@Setter
@RequiredArgsConstructor
public class QueryRequest {
    private String conversationId;
    private String question;
}
