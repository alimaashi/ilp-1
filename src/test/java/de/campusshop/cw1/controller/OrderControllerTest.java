package de.campusshop.cw1.controller;

import de.campusshop.cw1.dto.OrderItemResponse;
import de.campusshop.cw1.dto.OrderResponse;
import de.campusshop.cw1.dto.PartnerOrderRequest;
import de.campusshop.cw1.exception.DuplicateOrderException;
import de.campusshop.cw1.exception.OrderNotFoundException;
import de.campusshop.cw1.exception.StorageException;
import de.campusshop.cw1.model.OrderStatus;
import de.campusshop.cw1.service.OrderService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.stream.Stream;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;


@WebMvcTest(OrderController.class)
class OrderControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private OrderService service;

    private static final String ORDER_ID = "550e8400-e29b-41d4-a716-446655440003";
    private static final String PARTNER_ORDER_ID = "550e8400-e29b-41d4-a716-446655440001";
    private static final String CUSTOMER_ID = "550e8400-e29b-41d4-a716-446655440002";

    private static final String VALID_REQUEST = """
            {
                "partnerOrderId": "550e8400-e29b-41d4-a716-446655440001",
                "buyer": {
                    "id": "550e8400-e29b-41d4-a716-446655440002",
                    "fullName": "Alex Smith",
                    "email": "alex.smith@example.com"
                },
                "items": [
                    {
                        "sku": "SKU-001",
                        "name": "Test product",
                        "quantity": 2,
                        "unitPrice": 10.50
                    }
                ]
            }
            """;

    // Helpers

    /** A valid request where only the item's quantity and unitPrice vary (raw JSON values). */
    private static String requestWithItem(String quantity, String unitPrice) {
        return """
                {
                    "partnerOrderId": "550e8400-e29b-41d4-a716-446655440001",
                    "buyer": {
                        "id": "550e8400-e29b-41d4-a716-446655440002",
                        "fullName": "Alex Smith",
                        "email": "alex.smith@example.com"
                    },
                    "items": [
                        {
                            "sku": "SKU-001",
                            "name": "Test product",
                            "quantity": %s,
                            "unitPrice": %s
                        }
                    ]
                }
                """.formatted(quantity, unitPrice);
    }

    private static OrderResponse sampleResponse(String orderId, String customerId) {
        return new OrderResponse(
                orderId,
                PARTNER_ORDER_ID,
                customerId,
                OrderStatus.IMPORTED,
                new BigDecimal("21.00"),
                Instant.parse("2026-10-28T12:00:00Z"),
                List.of(new OrderItemResponse(
                        "SKU-001",
                        "Test product",
                        2,
                        new BigDecimal("10.50")
                ))
        );
    }

    private void expectRejected(String body) throws Exception {
        mockMvc.perform(post("/partner-orders")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));

        verifyNoInteractions(service);
    }

    private void expectAccepted(String body) throws Exception {
        when(service.importOrder(any(PartnerOrderRequest.class)))
                .thenReturn(sampleResponse(ORDER_ID, CUSTOMER_ID));

        mockMvc.perform(post("/partner-orders")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isCreated());

        verify(service).importOrder(any(PartnerOrderRequest.class));
    }

    // Existing tests (ILP coursework)

    // I1
    @Test
    void validPostReturns201AndOrderBody() throws Exception {
        OrderResponse response = new OrderResponse(
                "550e8400-e29b-41d4-a716-446655440003",
                "550e8400-e29b-41d4-a716-446655440001",
                "550e8400-e29b-41d4-a716-446655440002",
                OrderStatus.IMPORTED,
                new BigDecimal("21.00"),
                Instant.parse("2026-10-28T12:00:00Z"),
                List.of(new OrderItemResponse(
                        "SKU-001",
                        "Test product",
                        2,
                        new BigDecimal("10.50")
                ))
        );

        when(service.importOrder(any(PartnerOrderRequest.class)))
                .thenReturn(response);

        mockMvc.perform(post("/partner-orders")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(VALID_REQUEST))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.orderId")
                        .value("550e8400-e29b-41d4-a716-446655440003"))
                .andExpect(jsonPath("$.externalOrderId")
                        .value("550e8400-e29b-41d4-a716-446655440001"))
                .andExpect(jsonPath("$.customerId")
                        .value("550e8400-e29b-41d4-a716-446655440002"))
                .andExpect(jsonPath("$.status").value("IMPORTED"))
                .andExpect(jsonPath("$.totalAmount").value(21.00));
    }

    // I10
    @Test
    void emptyItemsReturns400AndDoesNotCallService() throws Exception {
        String invalidRequest = """
                {
                    "partnerOrderId": "550e8400-e29b-41d4-a716-446655440001",
                    "buyer": {
                        "id": "550e8400-e29b-41d4-a716-446655440002",
                        "fullName": "Alex Smith",
                        "email": "alex.smith@example.com"
                    },
                    "items": []
                }
                """;

        mockMvc.perform(post("/partner-orders")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(invalidRequest))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));

        verifyNoInteractions(service);
    }

    // I11
    @Test
    void malformedJsonReturns400() throws Exception {
        String malformedRequest = """
                {
                    "partnerOrderId": "550e8400-e29b-41d4-a716-446655440001",
                    "buyer":
                """;

        mockMvc.perform(post("/partner-orders")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(malformedRequest))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("MALFORMED_JSON"));

        verifyNoInteractions(service);
    }

    // Boundary values

    // I2
    @Test
    void negativeQuantityReturns400AndDoesNotCallService() throws Exception {
        expectRejected(requestWithItem("-1", "10.50"));
    }

    // I3
    @Test
    void zeroQuantityReturns400AndDoesNotCallService() throws Exception {
        expectRejected(requestWithItem("0", "10.50"));
    }

    // I4
    @Test
    void quantityOfOneIsAccepted() throws Exception {
        expectAccepted(requestWithItem("1", "10.50"));
    }

    // I5
    @Test
    void negativeUnitPriceReturns400AndDoesNotCallService() throws Exception {
        expectRejected(requestWithItem("2", "-0.01"));
    }

    // I6
    @Test
    void zeroUnitPriceIsAccepted() throws Exception {
        expectAccepted(requestWithItem("2", "0"));
    }

    // Blank, missing and invalid fields

    static Stream<Arguments> blankFields() {
        return Stream.of(
                Arguments.of("partnerOrderId",
                        VALID_REQUEST.replace(
                                "\"partnerOrderId\": \"" + PARTNER_ORDER_ID + "\"",
                                "\"partnerOrderId\": \"\"")),
                Arguments.of("buyer.id",
                        VALID_REQUEST.replace(
                                "\"id\": \"" + CUSTOMER_ID + "\"",
                                "\"id\": \"   \"")),
                Arguments.of("buyer.fullName",
                        VALID_REQUEST.replace(
                                "\"fullName\": \"Alex Smith\"",
                                "\"fullName\": \"\"")),
                Arguments.of("items[0].sku",
                        VALID_REQUEST.replace(
                                "\"sku\": \"SKU-001\"",
                                "\"sku\": \"\""))
        );
    }

    // I7
    @ParameterizedTest(name = "blank {0} returns 400")
    @MethodSource("blankFields")
    void blankRequiredFieldReturns400AndDoesNotCallService(String field, String body) throws Exception {
        expectRejected(body);
    }

    static Stream<Arguments> missingFields() {
        return Stream.of(
                Arguments.of("partnerOrderId",
                        VALID_REQUEST.replace(
                                "\"partnerOrderId\": \"" + PARTNER_ORDER_ID + "\",", "")),
                Arguments.of("buyer.id",
                        VALID_REQUEST.replace(
                                "\"id\": \"" + CUSTOMER_ID + "\",", "")),
                Arguments.of("buyer",
                        """
                        {
                            "partnerOrderId": "550e8400-e29b-41d4-a716-446655440001",
                            "items": [
                                { "sku": "SKU-001", "name": "Test product", "quantity": 2, "unitPrice": 10.50 }
                            ]
                        }
                        """),
                Arguments.of("items",
                        """
                        {
                            "partnerOrderId": "550e8400-e29b-41d4-a716-446655440001",
                            "buyer": {
                                "id": "550e8400-e29b-41d4-a716-446655440002",
                                "fullName": "Alex Smith",
                                "email": "alex.smith@example.com"
                            }
                        }
                        """)
        );
    }

    // I8
    @ParameterizedTest(name = "missing {0} returns 400")
    @MethodSource("missingFields")
    void missingRequiredFieldReturns400AndDoesNotCallService(String field, String body) throws Exception {
        expectRejected(body);
    }

    // I9
    @Test
    void invalidEmailReturns400AndDoesNotCallService() throws Exception {
        expectRejected(VALID_REQUEST.replace(
                "\"email\": \"alex.smith@example.com\"",
                "\"email\": \"not-an-email\""));
    }

    // Read and delete endpoints

    // I12
    @Test
    void getAllOrdersReturns200AndAllOrders() throws Exception {
        String secondOrderId = "550e8400-e29b-41d4-a716-446655440004";
        when(service.findAll()).thenReturn(List.of(
                sampleResponse(ORDER_ID, CUSTOMER_ID),
                sampleResponse(secondOrderId, CUSTOMER_ID)
        ));

        mockMvc.perform(get("/orders"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[0].orderId").value(ORDER_ID))
                .andExpect(jsonPath("$[1].orderId").value(secondOrderId));

        verify(service).findAll();
    }

    // I13
    @Test
    void getOrderByIdReturns200AndOrderBody() throws Exception {
        when(service.findById(ORDER_ID)).thenReturn(sampleResponse(ORDER_ID, CUSTOMER_ID));

        mockMvc.perform(get("/orders/{id}", ORDER_ID))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.orderId").value(ORDER_ID))
                .andExpect(jsonPath("$.externalOrderId").value(PARTNER_ORDER_ID))
                .andExpect(jsonPath("$.customerId").value(CUSTOMER_ID))
                .andExpect(jsonPath("$.status").value("IMPORTED"))
                .andExpect(jsonPath("$.createdAt").value("2026-10-28T12:00:00Z"))
                .andExpect(jsonPath("$.items[0].sku").value("SKU-001"));

        verify(service).findById(ORDER_ID);
    }

    // I14
    @Test
    void getOrdersByCustomerReturns200AndCustomersOrders() throws Exception {
        when(service.findByCustomerId(CUSTOMER_ID))
                .thenReturn(List.of(sampleResponse(ORDER_ID, CUSTOMER_ID)));

        mockMvc.perform(get("/orders/customer/{customerId}", CUSTOMER_ID))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].orderId").value(ORDER_ID))
                .andExpect(jsonPath("$[0].customerId").value(CUSTOMER_ID));

        verify(service).findByCustomerId(CUSTOMER_ID);
    }

    // I15
    @Test
    void deleteOrderReturns204WithEmptyBody() throws Exception {
        mockMvc.perform(delete("/orders/{id}", ORDER_ID))
                .andExpect(status().isNoContent())
                .andExpect(content().string(""));

        verify(service).deleteById(ORDER_ID);
    }

    // Exception handling -> ErrorResponse

    private static final String UNKNOWN_ID = "00000000-0000-4000-8000-000000000000";

    // I29 (GET)
    @Test
    void getUnknownOrderReturns404WithErrorResponse() throws Exception {
        when(service.findById(UNKNOWN_ID))
                .thenThrow(new OrderNotFoundException(UNKNOWN_ID));

        mockMvc.perform(get("/orders/{id}", UNKNOWN_ID))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("ORDER_NOT_FOUND"))
                .andExpect(jsonPath("$.message").value(containsString(UNKNOWN_ID)))
                .andExpect(jsonPath("$.timestamp").exists());
    }

    // I29 (DELETE)
    @Test
    void deleteUnknownOrderReturns404WithErrorResponse() throws Exception {
        doThrow(new OrderNotFoundException(UNKNOWN_ID))
                .when(service).deleteById(UNKNOWN_ID);

        mockMvc.perform(delete("/orders/{id}", UNKNOWN_ID))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("ORDER_NOT_FOUND"))
                .andExpect(jsonPath("$.message").value(containsString(UNKNOWN_ID)))
                .andExpect(jsonPath("$.timestamp").exists());
    }

    // I30
    @Test
    void duplicateImportReturns409WithErrorResponse() throws Exception {
        when(service.importOrder(any(PartnerOrderRequest.class)))
                .thenThrow(new DuplicateOrderException(PARTNER_ORDER_ID));

        mockMvc.perform(post("/partner-orders")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(VALID_REQUEST))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("DUPLICATE_ORDER"))
                .andExpect(jsonPath("$.message").value(containsString(PARTNER_ORDER_ID)))
                .andExpect(jsonPath("$.timestamp").exists());
    }

    // I31
    @Test
    void storageFailureReturns500WithGenericErrorResponse() throws Exception {
        String internalDetail = "/app/data/orders.json: No space left on device";
        when(service.importOrder(any(PartnerOrderRequest.class)))
                .thenThrow(new StorageException(
                        "Failed to write order store",
                        new java.io.IOException(internalDetail)));

        mockMvc.perform(post("/partner-orders")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(VALID_REQUEST))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.code").value("STORAGE_ERROR"))
                .andExpect(jsonPath("$.message")
                        .value("An error occurred while accessing order storage"))
                // internal details (paths, causes) must not leak to the caller
                .andExpect(content().string(not(containsString(internalDetail))))
                .andExpect(jsonPath("$.timestamp").exists());
    }
}