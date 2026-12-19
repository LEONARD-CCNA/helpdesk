package io.github.leonardccna.helpdesk.web;

import io.github.leonardccna.helpdesk.Config;
import io.github.leonardccna.helpdesk.db.Db;
import io.github.leonardccna.helpdesk.service.TicketService;
import io.github.leonardccna.helpdesk.service.UserService;

/** The services every servlet and filter shares, handed to each one when the app starts. */
public record AppContext(Config config, Db db, UserService users, TicketService tickets, String assetVersion) {
}
