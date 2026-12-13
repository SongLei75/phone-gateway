mod api;
mod channels;
mod config;
mod device;
mod push;
mod tasks;

use std::{error::Error, sync::Arc};

#[tokio::main]
async fn main() -> Result<(), Box<dyn Error>> {
    let config = config::Config::from_env()?;
    let devices = device::Store::open(&config.db_path)?;
    let delivery = push::Delivery::new(&config)?;
    let state = Arc::new(api::AppState {
        devices,
        delivery,
        registration_secret: config.registration_secret,
        tasks: tasks::Tasks::new(),
    });
    let listener = tokio::net::TcpListener::bind(&config.bind_addr).await?;
    println!("phone-gateway listening on {}", listener.local_addr()?);
    axum::serve(listener, api::router(state)).await?;
    Ok(())
}
