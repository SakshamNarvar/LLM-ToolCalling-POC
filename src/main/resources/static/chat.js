"use strict";

const modes = {
    groq: {
        name: "Groq",
        endpoint: "/api/llm/chat",
        description: "Ask about Sakila’s films, rentals, and stores, or bring a general question.",
        examples: ["How long is Academy Dinosaur?", "How many films are in Sakila?", "What is the current date?"]
    },
    tribuo: {
        name: "Tribuo",
        endpoint: "/api/nlp/chat",
        description: "Look up a film’s runtime by title using the local Tribuo models.",
        examples: ["How long is Academy Dinosaur?", "What is the runtime of Alien Center?"]
    }
};

const form = document.querySelector("#chat-form");
const question = document.querySelector("#question");
const send = document.querySelector("#send");
const train = document.querySelector("#train");
const status = document.querySelector("#status");
const transcript = document.querySelector("#transcript");
const scroll = document.querySelector("#chat-scroll");
const welcome = document.querySelector("#welcome");
const examples = document.querySelector("#examples");
const description = document.querySelector("#welcome-description");
const badge = document.querySelector("#mode-badge");
const modeButtons = document.querySelectorAll("[data-mode]");

function newConversation() {
    const random = crypto.getRandomValues(new Uint8Array(16));
    return {
        id: Array.from(random, byte => byte.toString(16).padStart(2, "0")).join(""),
        messages: [],
        pending: false,
        draft: ""
    };
}

const conversations = { groq: newConversation(), tribuo: newConversation() };
let activeMode = "groq";
let training = false;
let trainingStatus = "";

for (const button of modeButtons) {
    button.addEventListener("click", () => {
        conversations[activeMode].draft = question.value;
        activeMode = button.dataset.mode;
        question.value = conversations[activeMode].draft;
        render();
    });
}

document.querySelector("#new-chat").addEventListener("click", () => {
    conversations[activeMode] = newConversation();
    question.value = "";
    render();
    question.focus();
});

form.addEventListener("submit", async event => {
    event.preventDefault();
    const mode = activeMode;
    const current = conversations[mode];
    const text = question.value.trim();
    if (!text || current.pending || (mode === "tribuo" && training)) return;

    current.messages.push({ role: "user", text });
    current.pending = true;
    current.draft = "";
    question.value = "";
    render();
    question.focus();

    try {
        const reply = await post(modes[mode].endpoint, { conversationId: current.id, question: text });
        if (typeof reply.conversationId === "string" && reply.conversationId) {
            current.id = reply.conversationId;
        }
        current.messages.push({ role: "assistant", text: reply.answer || "The server returned an empty answer." });
    } catch (error) {
        current.messages.push({ role: "assistant", text: error.message, error: true });
    } finally {
        current.pending = false;
        if (activeMode === mode && conversations[mode] === current) render();
    }
});

train.addEventListener("click", async () => {
    if (training || conversations.tribuo.pending) return;
    training = true;
    trainingStatus = "";
    render();

    try {
        const reply = await post("/api/nlp/train");
        if (reply.status !== "trained") throw new Error("The server did not confirm training.");
        trainingStatus = "Tribuo models are ready.";
    } catch (error) {
        trainingStatus = error.message;
    } finally {
        training = false;
        if (activeMode === "tribuo") render();
    }
});

async function post(endpoint, data) {
    const request = { method: "POST" };
    if (data !== undefined) {
        request.headers = { "Content-Type": "application/json" };
        request.body = JSON.stringify(data);
    }
    let response;
    try {
        response = await fetch(endpoint, request);
    } catch {
        throw new Error("Could not reach the chatbot. Check that Spring Boot is running.");
    }
    const reply = await response.json().catch(() => ({})) || {};
    if (!response.ok) {
        if (response.status === 503 && reply.answer && reply.answer.includes("/api/nlp/train")) {
            throw new Error("Train the Tribuo models using the button in the sidebar, then try again.");
        }
        const detail = reply.answer || reply.message;
        throw new Error(detail || `The request failed (HTTP ${response.status}).`);
    }
    return reply;
}

function render() {
    const current = conversations[activeMode];
    const mode = modes[activeMode];
    const inTribuo = activeMode === "tribuo";
    badge.textContent = mode.name;
    description.textContent = mode.description;
    for (const button of modeButtons) {
        button.setAttribute("aria-pressed", String(button.dataset.mode === activeMode));
    }
    train.hidden = !inTribuo;
    train.disabled = training || current.pending;
    send.disabled = current.pending || (inTribuo && training);
    status.textContent = current.pending ? `Waiting for ${mode.name}…`
        : (inTribuo ? (training ? "Training Tribuo models…" : trainingStatus) : "");

    welcome.hidden = current.messages.length > 0;
    examples.replaceChildren(...mode.examples.map(text => {
        const button = document.createElement("button");
        button.type = "button";
        button.className = "example";
        button.textContent = text;
        button.addEventListener("click", () => {
            question.value = text;
            question.focus();
        });
        return button;
    }));
    transcript.replaceChildren(...current.messages.map(message => {
        const article = document.createElement("article");
        article.className = `message ${message.role}${message.error ? " error" : ""}`;
        const author = document.createElement("span");
        author.className = "author";
        author.textContent = message.role === "user" ? "You" : mode.name;
        const body = document.createElement("p");
        body.textContent = message.text;
        article.append(author, body);
        return article;
    }));
    scroll.scrollTop = scroll.scrollHeight;
}

render();
