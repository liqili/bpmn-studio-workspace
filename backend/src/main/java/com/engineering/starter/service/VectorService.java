package com.engineering.starter.service;

import dev.langchain4j.data.document.Document;
import dev.langchain4j.data.document.loader.FileSystemDocumentLoader;
import dev.langchain4j.data.document.splitter.DocumentSplitters;
import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.model.embedding.EmbeddingModel;
import dev.langchain4j.store.embedding.EmbeddingStore;
import dev.langchain4j.store.embedding.EmbeddingStoreIngestor;
import com.engineering.starter.config.VectorStoreConfig;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.Resource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.file.Paths;

@Service
public class VectorService {

    @Value("classpath:bpmn-rules.txt")
    private Resource bpmnRulesResource;

    private final EmbeddingStore<TextSegment> embeddingStore;
    private final EmbeddingModel embeddingModel;
    private final JdbcTemplate jdbcTemplate;

    // Constructor injection reuses your existing configuration beans smoothly
    public VectorService(EmbeddingStore<TextSegment> embeddingStore, EmbeddingModel embeddingModel, JdbcTemplate jdbcTemplate) {
        this.embeddingStore = embeddingStore;
        this.embeddingModel = embeddingModel;
        this.jdbcTemplate = jdbcTemplate;
    }

    /**
     * Prepares the database environment and seeds your local BPMN text rules
     * into PostgreSQL if the vector space is empty.
     */
    public void prepareAndSeedVectors() {
        // 1. Ensure the pgvector extension exists in the Postgres instance
        jdbcTemplate.execute("CREATE EXTENSION IF NOT EXISTS vector;");

        // 2. Idempotency Check: Prevent duplicate embedding generation and API costs
        if (isVectorTablePopulated()) {
            System.out.println("BPMN Vector knowledge base is already initialized. Skipping ingestion.");
            return;
        }

        System.out.println("Initializing BPMN Knowledge base vectors with the in-process embedding model...");

        try {
            // 4. Delegate heavy lifting directly to LangChain4j's native document loaders
            // If bpmnRulesResource is a Spring FileSystemResource:
            Document document = FileSystemDocumentLoader.loadDocument(Paths.get(bpmnRulesResource.getURI()));

            // ALTERNATIVE (If it's a ClassPathResource or inside a JAR):
            // Document document = UrlDocumentLoader.load(bpmnRulesResource.getURL(), new TextDocumentParser());

            // 5. Hand off the Document to the ingestor setup
            EmbeddingStoreIngestor ingestor = EmbeddingStoreIngestor.builder()
                    .documentSplitter(DocumentSplitters.recursive(400, 50))
                    .embeddingModel(embeddingModel)
                    .embeddingStore(embeddingStore)
                    .build();

            ingestor.ingest(document);
            System.out.println("Successfully ingested BPMN specification tokens into PostgreSQL.");

        } catch (IOException e) {
            System.err.println("Critical failure loading seeding file structural records: " + e.getMessage());
            throw new RuntimeException("Vector database seeding routine aborted due to parsing failure", e);
        }
    }

    /**
     * Safe query checker. Prevents crashing if LangChain4j hasn't completed
     * execution of its automatic "CREATE TABLE IF NOT EXISTS" command yet.
     */
    private boolean isVectorTablePopulated() {
        try {
            Integer count = jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM " + VectorStoreConfig.VECTOR_TABLE, Integer.class);
            return count != null && count > 0;
        } catch (Exception e) {
            // Catches table relation missing states on a completely blank database initial boot
            return false;
        }
    }
}